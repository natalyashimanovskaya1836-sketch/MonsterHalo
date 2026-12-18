/* 玩机小白，有漏洞勿喷。
 * 仅限 iQOO 13（V2408A）· Android 17 / PD2408D_A_17.2.13.3.W10 实测。
 */
// halo_hook_pub / halo_hook17（同一份逻辑，路径不同）
// 轮询 prefs → 312 ioctl；ptrace attach vlight-service，默认只拦 STOP
// filter=block 只在“光环开启”时连官方 SET/EFF 一起拦；关闭光环后官方灯效一律放行
// 多段：prefs.stages（字符串变化时复位计时）；stage_on 是总开关；mode=11 关灯优先
// 状态：halo_status.json（含 attached，表示真的接管了灯光服务）
//
// 注意：
//   - 只在效果指纹变化时 SET，绝不逐帧下发
//   - 亮度 = 颜色 ARGB 的 A 通道；每通道压到 200
//   - 时间参数是原始毫秒
//
// 用法: halo_hook [vlight-service pid]
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <signal.h>
#include <unistd.h>
#include <fcntl.h>
#include <stdint.h>
#include <pthread.h>
#include <time.h>
#include <sys/ptrace.h>
#include <sys/wait.h>
#include <sys/uio.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <sys/file.h>
#include <elf.h>
#include <asm/ptrace.h>
#include <dirent.h>

static volatile sig_atomic_t g_stop = 0;
static volatile int g_attached = 0;   // 是否真的接管了 vlight-service（写进状态文件）
static int g_apply_ok = 1;            // 最近一次效果下发是否成功
static int g_apply_errno = 0;
static long long g_last_ok_ts = 0;
static char g_fw[64] = "";            // ro.build.display.id，写进状态文件方便诊断
static void on_sig(int s) { (void)s; g_stop = 1; }

#define CMD_SET  0xc1387612UL
#define CMD_EFF  0xc020760cUL
#define CMD_STOP 0x0000760fUL
#define SZ 312

#define PREFS   "/data/user/0/com.dsh.halo.pub/shared_prefs/halo.xml"
#define ST_DIR  "/storage/emulated/0/Android/data/com.dsh.halo.pub/files"
#define ST_PATH ST_DIR "/halo_status.json"
#define LOCK_PATH "/data/local/tmp/monster_halo.lock"


static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static int g_fd = -1;
static int g_lock_fd = -1;
static unsigned long g_blocked = 0;
static int g_block_set = 0;   // 0=只拦stop；1=光环开启时全部拦（关闭后仍放行官方）
static long long g_last_sys_set = 0;
static unsigned int g_seen_cmds[12];
static int g_seen_n = 0;
static void note_cmd(unsigned int cmd) {
    for (int i = 0; i < g_seen_n; i++) if (g_seen_cmds[i] == cmd) return;
    if (g_seen_n < 12) {
        g_seen_cmds[g_seen_n++] = cmd;
        fprintf(stderr, "[hook] seen cmd=0x%x\n", cmd);
    }
}  // vlight-service 最近一次 SET 的时间

// ---------- prefs ----------
static int   mode_code = 0;
static uint32_t cols[4] = { 0xFFFF2979u, 0xFFFF0000u, 0xFFFFD400u, 0xFF9C27FFu };
static int   bright[4] = { 0, 0, 0, 0 };
static int   t1 = 1000, t2 = 0, t3 = 1000, t4 = 0;
static int   speed_ms = 0;
static int   u18_ms = 0;
static int   amp = 100;

// 官方 WorkMode 覆盖：App 在“+”开发界面里选 0–10。
// 没配逐灯时序时只替换 312.type；配了 work_timing_<type> 时改用四灯 t1–t4/u18。
// 默认关闭，关闭时原有映射不变。
static int   work_mode_on = 0;
static int   work_mode = 0;
static int   work_timing_on = 0;       // 选中的官方 type 是否带自定义逐灯时序
static int   work_timing[4][5];        // 每灯 t1,t2,t3,t4,u18
static int   g_last_type = 0;

// 场景配置


// 运行态
// stages
#define MAX_STAGES 8
static int stages_n = 0;
static int st_mode[MAX_STAGES];
static uint32_t st_color[MAX_STAGES];
static int st_ms[MAX_STAGES];
static int stage_loop = 1;
static int stages_on = 1;    // 多段总开关；App 可在手动选效果/试听时暂停它
static char g_eff_fp[512] = "";
static long long g_stage_at = 0;
static int g_stage_idx = 0;

static unsigned char P[SZ];

// ---------- 工具 ----------
static long long now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long)ts.tv_sec * 1000LL + ts.tv_nsec / 1000000LL;
}
// ptrace 主线程判断“现在是不是关灯”要用最终生效的 mode：
// 顶层 mode=11 优先；否则多段开启时看当前 stage。这样 stage 选“关闭”时也会放行官方灯效。
static int effective_mode_snapshot(void) {
    pthread_mutex_lock(&g_lock);
    int m = mode_code;
    if (m != 11 && !work_mode_on && stages_n > 0 && stages_on) {
        int idx = g_stage_idx;
        if (idx >= 0 && idx < stages_n) m = st_mode[idx];
    }
    pthread_mutex_unlock(&g_lock);
    return m;
}
static uint32_t scale_a(uint32_t argb, int pct) {
    if (pct <= 0) return 0;
    if (pct > 100) pct = 100;
    uint32_t a = (argb >> 24) & 0xff;
    a = a * (uint32_t)pct / 100u;
    return (argb & 0xFFFFFFu) | (a << 24);
}
static int enc(int ms, int q8) {
    if (ms < 0) ms = 0;
    if (ms > 60000) ms = 60000;
    return q8 ? ms * 256 : ms;
}

// ---------- 发包 ----------
static int send_packet(int type, uint32_t c[4], int q8,
                       const int tl[4][4], const int ul[4], int tt, int repeat) {
    if (g_fd < 0) g_fd = open("/dev/vlight", O_RDWR);
    if (g_fd < 0) {
        int e = errno;
        static int elog_open = 0;
        if (elog_open < 8) {
            elog_open++;
            fprintf(stderr, "[apply] open /dev/vlight failed errno=%d (%s)\n", e, strerror(e));
        }
        g_apply_errno = e;
        return -1;
    }
    memset(P, 0, sizeof(P));
    *(uint32_t *)(P + 0x00) = (uint32_t)type;
    *(uint32_t *)(P + 0x04) = 4;
    for (int i = 0; i < 4; i++) {
        unsigned char *b = P + 8 + 28 * i;
        *(uint32_t *)(b + 0)  = (uint32_t)i;
        *(uint32_t *)(b + 4)  = c[i];
        *(uint32_t *)(b + 8)  = (uint32_t)enc(tl[i][0], q8);
        *(uint32_t *)(b + 12) = (uint32_t)enc(tl[i][1], q8);
        *(uint32_t *)(b + 16) = (uint32_t)enc(tl[i][2], q8);
        *(uint32_t *)(b + 20) = (uint32_t)enc(tl[i][3], q8);
        *(uint32_t *)(b + 24) = (uint32_t)enc(ul[i], q8);
    }
    *(uint32_t *)(P + 288) = (uint32_t)tt;
    *(uint32_t *)(P + 292) = (uint32_t)repeat;
    int r = ioctl(g_fd, CMD_SET, P);
    if (r != 0) {
        int e = errno;
        static int elog = 0;
        if (elog < 8) {
            elog++;
            fprintf(stderr, "[apply] SET ioctl r=%d errno=%d (%s)\n", r, e, strerror(e));
        }
        g_apply_errno = e;
        return -1;
    }
    return 0;
}

static int read_small(const char *path, char *buf, int n);

// 确保灯电源已打开。effect=0 时芯片不通电，发什么效果都不亮。
// 写 1 = 开电源 + led_init，只在检测到 0x00 时写一次。
static int ensure_power(void) {
    char b[32];
    if (read_small("/sys/class/leds/aw22xxx_led/effect", b, sizeof(b)) < 0) return 1;  // 判断不了就不阻断
    if (!strstr(b, "0x00")) return 1;   // 已经通电
    int fd = open("/sys/class/leds/aw22xxx_led/effect", O_WRONLY);
    if (fd < 0) {
        fprintf(stderr, "[power] open effect failed errno=%d (%s)\n", errno, strerror(errno));
        return 0;
    }
    ssize_t w = write(fd, "1", 1);
    int e = errno;
    close(fd);
    if (w != 1) {
        fprintf(stderr, "[power] write effect failed errno=%d (%s)\n", e, strerror(e));
        return 0;
    }
    usleep(120000);
    char b2[32] = "";
    if (read_small("/sys/class/leds/aw22xxx_led/effect", b2, sizeof(b2)) == 0 && strstr(b2, "0x01")) {
        fprintf(stderr, "[power] effect 0x00 -> 0x01 ok\n");
        return 1;
    }
    fprintf(stderr, "[power] effect write failed (read back: %s)\n", b2);
    return 0;
}


// 通过官方 AIDL 下发效果：写 JSON 文件 -> app_process 调 HaloInject startfile
// 不碰裸寄存器，全部参数走官方 IVivoLightManager.startLightJson

// 直接写芯片寄存器（sysfs），不触发 led_init，颜色和状态都能保留

// 官方 32 字节效果命令：mode 1=限时 2=按周期，bright 0-100，dur 毫秒，id 官方效果 id

// ---------- 效果翻译 ----------
// 把 (mode, colors, period, amp/bright) 翻成 type + q8 + 四个时间参数


// ---------- 场景检测 ----------
static int read_small(const char *path, char *buf, int n) {
    int fd = open(path, O_RDONLY);
    if (fd < 0) return -1;
    int r = read(fd, buf, n - 1);
    close(fd);
    if (r < 0) return -1;
    buf[r] = 0;
    char *nl = strchr(buf, '\n');
    if (nl) *nl = 0;
    return 0;
}







// ---------- status 回写 ----------
static void write_status(void) {
    int nstages = stages_n;
    const char *sc = mode_code == 11 ? "off" : ((nstages > 0 && stages_on) ? "stages" : "idle");
    char path[256], tmp[256];
    snprintf(path, sizeof(path), "%s/.halo_status.tmp", ST_DIR);
    snprintf(tmp, sizeof(tmp), "%s", path);
    int fd = open(tmp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd < 0) return;
    char buf[512];
    int n = snprintf(buf, sizeof(buf),
                     "{\"scene\":\"%s\",\"mode\":%d,\"type\":%d,\"stages\":%d,\"attached\":%d,\"apply_ok\":%d,\"errno\":%d,\"pid\":%d,\"fw\":\"%s\",\"last_ok\":%lld,\"ts\":%lld}\n",
                     sc, mode_code, g_last_type, nstages, g_attached ? 1 : 0,
                     g_apply_ok ? 1 : 0, g_apply_errno, (int)getpid(), g_fw,
                     g_last_ok_ts, now_ms());
    if (write(fd, buf, n) != n) { close(fd); unlink(tmp); return; }
    close(fd);
    rename(tmp, ST_PATH);
}

// ---------- 生效效果 ----------
static int apply_light(int mode, uint32_t c[4], int period) {
    if (mode == 11) {
        uint32_t z[4] = { 0, 0, 0, 0 };
        int tl[4][4] = {{0}};
        int ul[4] = { 0, 0, 0, 0 };
        g_last_type = 0;
        int r = send_packet(0, z, 0, tl, ul, 0, -1);
        int s = -1;
        if (g_fd >= 0) s = ioctl(g_fd, CMD_STOP, NULL);
        if (r == 0 || s == 0) {
            fprintf(stderr, "[apply] off\n");
            return 0;
        }
        return -1;
    }
    // 应用 App 亮度/幅度（0 表示不缩放，沿用 v14 语义）
    for (int i = 0; i < 4; i++) {
        uint32_t v = c[i];
        if (v && bright[i] > 0) v = scale_a(v, bright[i]);
        if (v && amp < 100) v = scale_a(v, amp);
        c[i] = v;
    }
    // 每通道压到 200：满值 255 触发 pwm_x over 0xff，芯片反而把通道压暗
    uint32_t cc[4];
    for (int i = 0; i < 4; i++) {
        int r = (int)((c[i] >> 16) & 0xff), g = (int)((c[i] >> 8) & 0xff), b = (int)(c[i] & 0xff);
        if (r > 200) r = 200;
        if (g > 200) g = 200;
        if (b > 200) b = 200;
        cc[i] = (c[i] & 0xFF000000u) | ((uint32_t)r << 16) | ((uint32_t)g << 8) | (uint32_t)b;
    }
    int type = 3;
    int tt = 0x7FFFFFFF;
    int tz[4] = { 0, 0, 0, 0 };
    int log_period = 0;
    const char *kind = "breathe";
    if (mode == 0 || mode == 7) {
        // 常亮：type 0 单次下发（实测可长时间保持）
        type = 0;
        tz[0] = 1000; tz[1] = 0; tz[2] = 1000; tz[3] = 0;
        kind = "const";
    } else if (mode == 5 || mode == 6 || mode == 10) {
        // 流光/跑马：官方实测 type 5 + t=(0,period,0,0) + totalTime=0
        int pp = period >= 300 ? period : 5000;
        type = 5;
        tt = 0;
        tz[0] = 0; tz[1] = pp; tz[2] = 0; tz[3] = 0;
        log_period = pp;
        kind = "flowing";
    } else {
        // 呼吸/心跳/脉冲/闪烁：type 3 marquee 四段等分（四色渐变）
        int p = period >= 300 ? period : 2000;
        if (mode == 2) p = 1200;
        else if (mode == 3) p = 900;
        else if (mode == 4) p = 500;
        type = 3;
        tz[0] = p / 4; tz[1] = p / 4; tz[2] = p / 4; tz[3] = p / 4;
        log_period = p;
        kind = "breathe";
    }

    // 只选官方 type 时沿用原时间模板；该 type 配了逐灯时序则用它，
    // totalTime 按实验值固定为 0x7FFFFFFF。
    int custom = work_mode_on && work_timing_on;
    int tl[4][4];
    int ul[4];
    for (int i = 0; i < 4; i++) {
        for (int j = 0; j < 4; j++) tl[i][j] = custom ? work_timing[i][j] : tz[j];
        ul[i] = custom ? work_timing[i][4] : u18_ms;
    }
    if (work_mode_on) type = work_mode;
    if (custom) tt = 0x7FFFFFFF;
    g_last_type = type;
    int r = send_packet(type, cc, 0, tl, ul, tt, -1);
    if (r == 0) {
        if (work_mode_on) {
            fprintf(stderr, "[apply] official type=%d custom=%d (mode=%d)\n",
                    type, custom, mode);
        } else if (!strcmp(kind, "const")) {
            fprintf(stderr, "[apply] const\n");
        } else {
            fprintf(stderr, "[apply] %s period=%d\n", kind, log_period);
        }
    }
    return r;
}

static void apply_effective(const char *why) {
    pthread_mutex_lock(&g_lock);

    int mode = mode_code;
    uint32_t base[4];
    memcpy(base, cols, sizeof(base));
    int period = speed_ms >= 300 ? speed_ms : 2000;
    const char *tag = "base";

    // 顶部光环开关关掉（mode=11）就全灭；多段总开关关掉时也不覆盖。
    // 官方 WorkMode 覆盖时忽略多段，保留基础效果的颜色/时序模板。
    if (mode_code != 11 && !work_mode_on && stages_n > 0 && stages_on) {
        if (g_stage_idx >= stages_n) g_stage_idx = 0;
        mode = st_mode[g_stage_idx];
        for (int i = 0; i < 4; i++) base[i] = st_color[g_stage_idx];
        tag = "stage";
    }

    char fp[512];
    int off = snprintf(fp, sizeof(fp),
                       "%s|%d|%08X%08X%08X%08X|%d|%d,%d,%d,%d|%d,%d|wm=%d:%d|wt=%d",
                       tag, mode, base[0], base[1], base[2], base[3], period,
                       bright[0], bright[1], bright[2], bright[3], amp, u18_ms,
                       work_mode_on, work_mode, work_timing_on);
    if (off > 0 && work_timing_on) {
        for (int i = 0; i < 4 && off < (int)sizeof(fp); i++) {
            int n = snprintf(fp + off, sizeof(fp) - (size_t)off,
                             "|%d,%d,%d,%d,%d",
                             work_timing[i][0], work_timing[i][1],
                             work_timing[i][2], work_timing[i][3],
                             work_timing[i][4]);
            if (n < 0) break;
            off += n;
        }
    }
    // 指纹相同也可能被外部断电；读取 effect 是安全的（绝不碰 reg）。
    if (mode != 11) {
        char eff[32];
        if (read_small("/sys/class/leds/aw22xxx_led/effect", eff, sizeof(eff)) == 0 &&
            strstr(eff, "0x00") != NULL) {
            g_eff_fp[0] = 0;
        }
    }
    if (!strcmp(fp, g_eff_fp)) {
        pthread_mutex_unlock(&g_lock);
        return;
    }

    // 用最终生效的 mode 判断电源（关闭优先；只有多段真正接管时才用 stage）
    if (mode != 11 && !ensure_power()) {
        static long long last_power_log = 0;
        long long t = now_ms();
        if (t - last_power_log >= 60000) {
            last_power_log = t;
            fprintf(stderr, "[apply] power not ready why=%s (will retry)\n", why);
        }
        g_apply_ok = 0;
        g_apply_errno = EIO;
        pthread_mutex_unlock(&g_lock);
        return;
    }

    int ok = (apply_light(mode, base, period) == 0);
    if (ok) {
        g_apply_ok = 1;
        g_apply_errno = 0;
        g_last_ok_ts = (long long)time(NULL);
    } else {
        g_apply_ok = 0;
    }
    if (ok) {
        // 只有真正下发成功才提交指纹；失败时不提交，watcher 每 2 秒重试
        snprintf(g_eff_fp, sizeof(g_eff_fp), "%s", fp);
        fprintf(stderr, "[apply] why=%s tag=%s mode=%d period=%d\n", why, tag, mode, period);
    } else {
        static long long last_fail_log = 0;
        long long t = now_ms();
        if (t - last_fail_log >= 60000) {
            last_fail_log = t;
            fprintf(stderr, "[apply] FAILED why=%s tag=%s mode=%d period=%d (will retry)\n",
                    why, tag, mode, period);
        }
    }
    pthread_mutex_unlock(&g_lock);
}

// ---------- prefs ----------
static int load_prefs_once(void);
static const char *str_in(const char *xml, const char *name, char *out, int n) {
    char key[80];
    // SharedPreferences 的字符串是 <string name="x">value</string>
    snprintf(key, sizeof(key), "<string name=\"%s\">", name);
    const char *p = strstr(xml, key);
    if (p) {
        p += strlen(key);
        const char *e = strstr(p, "</string>");
        if (!e) return NULL;
        int len = (int)(e - p);
        if (len >= n) len = n - 1;
        memcpy(out, p, len);
        out[len] = 0;
        return out;
    }
    // 兼容 <int name="x" value="..."> 形式
    snprintf(key, sizeof(key), "name=\"%s\" value=\"", name);
    p = strstr(xml, key);
    if (!p) return NULL;
    p += strlen(key);
    const char *e = strchr(p, '"');
    if (!e) return NULL;
    int len = (int)(e - p);
    if (len >= n) len = n - 1;
    memcpy(out, p, len);
    out[len] = 0;
    return out;
}
static int parse_int(const char *xml, const char *name, int def) {
    char key[64];
    snprintf(key, sizeof(key), "name=\"%s\" value=\"", name);
    const char *p = strstr(xml, key);
    if (!p) return def;
    p += strlen(key);
    return atoi(p);
}
// 区分“键不存在”和“值就是 -1”（-1 是合法的纯白颜色）
static int parse_int_opt(const char *xml, const char *name, int *out) {
    char key[64];
    snprintf(key, sizeof(key), "name=\"%s\" value=\"", name);
    const char *p = strstr(xml, key);
    if (!p) return 0;
    *out = atoi(p + strlen(key));
    return 1;
}

// 一灯五个数：t1,t2,t3,t4,u18，单位毫秒；越界钳到 0–60000。
static int parse_lamp_timing(const char *s, int out[5]) {
    int a[5];
    if (!s || sscanf(s, "%d,%d,%d,%d,%d",
                     &a[0], &a[1], &a[2], &a[3], &a[4]) != 5) return 0;
    for (int i = 0; i < 5; i++) {
        if (a[i] < 0) a[i] = 0;
        if (a[i] > 60000) a[i] = 60000;
        out[i] = a[i];
    }
    return 1;
}

// App 写 work_timing_<type>：四灯用分号分隔，每灯 t1,t2,t3,t4,u18。
static int parse_work_timing(const char *s, int out[4][5]) {
    char buf[512];
    if (!s || !*s) return 0;
    snprintf(buf, sizeof(buf), "%s", s);
    char *save = NULL;
    char *tok = strtok_r(buf, ";", &save);
    int lamp = 0;
    while (tok) {
        if (lamp >= 4) return 0;
        if (!parse_lamp_timing(tok, out[lamp])) return 0;
        lamp++;
        tok = strtok_r(NULL, ";", &save);
    }
    return lamp == 4;
}

static void parse_stages(const char *s) {
    stages_n = 0;
    if (!s || !*s) return;
    char buf[1024];
    snprintf(buf, sizeof(buf), "%s", s);
    char *save = NULL;
    char *tok = strtok_r(buf, ";", &save);
    while (tok && stages_n < MAX_STAGES) {
        int m = 0, ms = 0;
        unsigned long c = 0;
        if (sscanf(tok, "%d:%lx:%d", &m, &c, &ms) == 3) {
            if (ms < 500) ms = 500;
            if (ms > 30000) ms = 30000;
            st_mode[stages_n] = (m >= 0 && m <= 11) ? m : 0;
            st_color[stages_n] = 0xFF000000u | ((uint32_t)c & 0xFFFFFFu);
            st_ms[stages_n] = ms;
            stages_n++;
        }
        tok = strtok_r(NULL, ";", &save);
    }
}

static int load_prefs_once(void) {
    char buf[65536];
    int fd = open(PREFS, O_RDONLY);
    if (fd < 0) return -1;
    int n = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0) return -1;
    buf[n] = 0;

    int changed = 0;
    int om = mode_code;
    mode_code = parse_int(buf, "mode", 0);
    if (mode_code < 0 || mode_code > 11) mode_code = 0;
    if (mode_code != om) changed = 1;

    int v;
    if (parse_int_opt(buf, "p0", &v)) cols[0] = (uint32_t)v;
    if (parse_int_opt(buf, "p1", &v)) cols[1] = (uint32_t)v;
    if (parse_int_opt(buf, "p2", &v)) cols[2] = (uint32_t)v;
    if (parse_int_opt(buf, "p3", &v)) cols[3] = (uint32_t)v;
    bright[0] = parse_int(buf, "b0", 0);
    bright[1] = parse_int(buf, "b1", 0);
    bright[2] = parse_int(buf, "b2", 0);
    bright[3] = parse_int(buf, "b3", 0);
    t1 = parse_int(buf, "t1", 1000);
    t2 = parse_int(buf, "t2", 0);
    t3 = parse_int(buf, "t3", 1000);
    t4 = parse_int(buf, "t4", 0);
    speed_ms = parse_int(buf, "speed_ms", 0);
    u18_ms = parse_int(buf, "u18", 0);
    amp = parse_int(buf, "amp", 100);
    if (amp < 0) amp = 0;
    if (amp > 100) amp = 100;
    work_mode_on = parse_int(buf, "work_mode_on", 0) ? 1 : 0;
    work_mode = parse_int(buf, "work_mode", 0);
    if (work_mode < 0) work_mode = 0;
    if (work_mode > 10) work_mode = 10;
    work_timing_on = 0;
    if (work_mode_on) {
        char key[32], ts[512];
        snprintf(key, sizeof(key), "work_timing_%d", work_mode);
        ts[0] = 0;
        if (str_in(buf, key, ts, sizeof(ts)) && parse_work_timing(ts, work_timing)) {
            work_timing_on = 1;
        }
    }
    if (speed_ms >= 100) { t1 = speed_ms; t3 = speed_ms; }

    int old_n = stages_n;
    char st[1024] = "";
    str_in(buf, "stages", st, sizeof(st));
    // 段列表内容变了就复位计时与索引；否则删空再加回来可能直接跳过第一段
    {
        static char last_stages[1024] = "";
        if (strcmp(st, last_stages) != 0) {
            snprintf(last_stages, sizeof(last_stages), "%s", st);
            g_stage_idx = 0;
            g_stage_at = 0;
        }
    }
    parse_stages(st);
    stage_loop = parse_int(buf, "stage_loop", 1);
    stages_on = parse_int(buf, "stage_on", 1) ? 1 : 0;
    if (stages_n != old_n) changed = 1;

    return changed;
}

// ---------- watcher ----------
static void *watcher(void *arg) {
    (void)arg;
    long last_sec = 0, last_nsec = -1, last_size = -1;
    unsigned long last_ino = 0;
    int pending = 0;
    long long pending_at = 0;
    long long last_status = 0;
    struct stat st;
    while (!g_stop) {
        usleep(150000);
        if (stat(PREFS, &st) == 0) {
            if (st.st_mtim.tv_sec != last_sec ||
                st.st_mtim.tv_nsec != last_nsec ||
                st.st_size != last_size ||
                (unsigned long)st.st_ino != last_ino) {
                last_sec = st.st_mtim.tv_sec;
                last_nsec = st.st_mtim.tv_nsec;
                last_size = st.st_size;
                last_ino = (unsigned long)st.st_ino;
                pending = 1;
                pending_at = now_ms();
            }
        }
        if (pending && now_ms() - pending_at >= 300) {
            pending = 0;
            pthread_mutex_lock(&g_lock);
            load_prefs_once();
            pthread_mutex_unlock(&g_lock);
            apply_effective("prefs");
        }
        // stages 到点切段。stage_loop=0 时只播一轮，停在最后一段。
        // 光环关掉（mode=11）或多段总开关关掉时切段暂停，重新打开后从当前段重新计时。
        int tick = 0;
        pthread_mutex_lock(&g_lock);
        if (stages_n > 0) {
            if (mode_code == 11 || !stages_on) {
                g_stage_at = now_ms();
            } else {
                long long at = g_stage_at;
                if (at == 0) { g_stage_at = now_ms(); at = g_stage_at; }
                if (now_ms() - at >= st_ms[g_stage_idx % stages_n]) {
                    if (stage_loop || g_stage_idx + 1 < stages_n) {
                        g_stage_idx = (g_stage_idx + 1) % stages_n;
                        g_stage_at = now_ms();
                        tick = 1;
                    }
                }
            }
        }
        pthread_mutex_unlock(&g_lock);
        if (tick) apply_effective("stage-tick");
        // 下发失败时每 2 秒重试一次（指纹不提交，所以会真正重发）
        static long long last_retry = 0;
        if (now_ms() - last_retry >= 2000) {
            last_retry = now_ms();
            apply_effective("retry");
        }
        // 状态回写：App 靠这个文件的 mtime 判断执行器还在不在
        if (now_ms() - last_status >= 2000) {
            last_status = now_ms();
            write_status();
        }
    }
    return NULL;
}

// ---------- 场景线程 ----------

// ---------- 找 vlight-service ----------
static pid_t find_vlight_pid(void) {
    DIR *d = opendir("/proc");
    if (!d) return -1;
    struct dirent *e;
    pid_t found = -1;
    while ((e = readdir(d)) != NULL) {
        if (e->d_name[0] < '0' || e->d_name[0] > '9') continue;
        char path[300], buf[256];
        snprintf(path, sizeof(path), "/proc/%s/cmdline", e->d_name);
        int fd = open(path, O_RDONLY);
        if (fd < 0) continue;
        int n = read(fd, buf, sizeof(buf) - 1);
        close(fd);
        if (n <= 0) continue;
        buf[n] = 0;
        // 只认 argv[0] 的进程名，避免 grep vlight-service 之类的进程被误 attach
        char *base = strrchr(buf, '/');
        base = base ? base + 1 : buf;
        if (strcmp(base, "vendor.vivo.hardware.vlight-service") == 0) {
            found = (pid_t)atoi(e->d_name);
            break;
        }
    }
    closedir(d);
    return found;
}

// ---------- ptrace ----------
static int regs_read(pid_t pid, struct user_pt_regs *r) {
    struct iovec iov = { r, sizeof(*r) };
    return ptrace(PTRACE_GETREGSET, pid, (void *)NT_PRSTATUS, &iov);
}
static int regs_write(pid_t pid, struct user_pt_regs *r) {
    struct iovec iov = { r, sizeof(*r) };
    return ptrace(PTRACE_SETREGSET, pid, (void *)NT_PRSTATUS, &iov);
}



// 读取 Android 属性。失败返回 -1（调用方自行决定是否继续）。
static int getprop_value(const char *name, char *out, int n) {
    int fds[2];
    if (pipe(fds) != 0) return -1;
    pid_t p = fork();
    if (p < 0) { close(fds[0]); close(fds[1]); return -1; }
    if (p == 0) {
        close(fds[0]);
        if (dup2(fds[1], STDOUT_FILENO) < 0) _exit(127);
        close(fds[1]);
        execl("/system/bin/getprop", "getprop", name, (char *)NULL);
        _exit(127);
    }
    close(fds[1]);
    int total = 0, r;
    while (total < n - 1 && (r = read(fds[0], out + total, (size_t)(n - 1 - total))) > 0)
        total += r;
    close(fds[0]);
    waitpid(p, NULL, 0);
    if (total <= 0) { out[0] = 0; return -1; }
    out[total] = 0;
    while (total > 0 && (out[total - 1] == '\n' || out[total - 1] == '\r' || out[total - 1] == ' '))
        out[--total] = 0;
    return 0;
}

int main(int argc, char **argv) {
    if (argc >= 2 && strcmp(argv[1], "--check-device") == 0) {
        char m[64] = "";
        int r = getprop_value("ro.product.model", m, sizeof(m));
        printf("model=%s rc=%d\n", m, r);
        return (r == 0 && strcasestr(m, "V2408A") != NULL) ? 0 : 1;
    }

    char model[64] = "";
    if (getprop_value("ro.product.model", model, sizeof(model)) == 0) {
        if (strcasestr(model, "V2408A") == NULL) {
            fprintf(stderr, "[hook] 不支持的机型 %s（只支持 iQOO 13 / V2408A），退出\n", model);
            return 2;
        }
    } else {
        fprintf(stderr, "[hook] 读不到 ro.product.model，继续（App 侧已检查机型）\n");
    }
    if (getprop_value("ro.build.display.id", g_fw, sizeof(g_fw)) != 0)
        g_fw[0] = 0;

    // 单实例锁：pub 与自用版共用同一个 lock，同一时间只能有一个执行器。
    // 正常退出/被杀时内核会释放 flock；锁文件本身保留。
    g_lock_fd = open(LOCK_PATH, O_RDWR | O_CREAT | O_CLOEXEC, 0600);
    if (g_lock_fd < 0) {
        fprintf(stderr, "[hook] open lock %s failed errno=%d (%s)\n",
                LOCK_PATH, errno, strerror(errno));
        return 3;
    }
    if (flock(g_lock_fd, LOCK_EX | LOCK_NB) != 0) {
        fprintf(stderr, "[hook] another executor is running, exiting\n");
        close(g_lock_fd);
        return 3;
    }

    // 不要 SA_RESTART：否则 SIGTERM 打断不了 waitpid，退出时会把 vlight-service 留在 syscall-stop
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = on_sig;
    sigemptyset(&sa.sa_mask);
    sa.sa_flags = 0;
    sigaction(SIGINT, &sa, NULL);
    sigaction(SIGTERM, &sa, NULL);

    {
        char fb[48] = "";
        if (read_small("/data/adb/monster_halo_pub/filter", fb, sizeof(fb)) == 0)
            g_block_set = (strstr(fb, "block") != NULL);
        fprintf(stderr, "[hook] filter=%s\n", g_block_set ? "block-system" : "pass-system");
    }

    load_prefs_once();
    g_fd = open("/dev/vlight", O_RDWR);
    fprintf(stderr, "[hook] v15 vlight fd=%d\n", g_fd);

    // 信号只给主线程（watcher 继承屏蔽），确保能打断卡在 waitpid 的主线程
    sigset_t sigs;
    sigemptyset(&sigs);
    sigaddset(&sigs, SIGINT);
    sigaddset(&sigs, SIGTERM);
    pthread_sigmask(SIG_BLOCK, &sigs, NULL);
    pthread_t tw;
    int have_watcher = (pthread_create(&tw, NULL, watcher, NULL) == 0);
    if (!have_watcher) fprintf(stderr, "[hook] watcher thread create failed\n");
    pthread_sigmask(SIG_UNBLOCK, &sigs, NULL);

    // 启动先按基础效果点一次
    apply_effective("boot");

    pid_t pid = (argc >= 2 && atoi(argv[1]) > 0) ? (pid_t)atoi(argv[1]) : find_vlight_pid();

    while (!g_stop) {
        g_attached = 0;
        if (pid <= 0 || kill(pid, 0) != 0) {
            pid = find_vlight_pid();
            usleep(1000000);
            continue;
        }
        if (ptrace(PTRACE_ATTACH, pid, NULL, NULL) != 0) {
            usleep(1000000);
            pid = -1;
            continue;
        }
        int st;
        int w;
        do { w = waitpid(pid, &st, __WALL); } while (w < 0 && errno == EINTR && !g_stop);
        if (w < 0) {
            fprintf(stderr, "[hook] attach waitpid failed pid=%d errno=%d (%s)\n",
                    pid, errno, strerror(errno));
            ptrace(PTRACE_DETACH, pid, NULL, NULL);
            usleep(500000);
            pid = -1;
            continue;
        }
        fprintf(stderr, "[hook] attached pid=%d\n", pid);
        pthread_mutex_lock(&g_lock);
        g_eff_fp[0] = 0;
        pthread_mutex_unlock(&g_lock);
        apply_effective("attach");

        if (ptrace(PTRACE_SETOPTIONS, pid, NULL, (void *)PTRACE_O_TRACESYSGOOD) != 0) {
            fprintf(stderr, "[hook] SETOPTIONS pid=%d failed errno=%d (%s)\n",
                    pid, errno, strerror(errno));
            ptrace(PTRACE_DETACH, pid, NULL, NULL);
            usleep(500000);
            pid = -1;
            continue;
        }
        if (ptrace(PTRACE_SYSCALL, pid, NULL, NULL) != 0) {
            fprintf(stderr, "[hook] PTRACE_SYSCALL(init) pid=%d failed errno=%d (%s)\n",
                    pid, errno, strerror(errno));
            ptrace(PTRACE_DETACH, pid, NULL, NULL);
            pid = -1;
            continue;
        }
        g_attached = 1;

        int in_sys = 0;
        int gone = 0;
        int dead = 0;   // 目标已经退出并被 waitpid 收走
        while (!g_stop && !gone) {
            pid_t t = waitpid(pid, &st, __WALL);
            if (t < 0) {
                if (errno == EINTR) continue;
                if (errno == ECHILD) dead = 1;
                fprintf(stderr, "[hook] waitpid pid=%d failed errno=%d (%s)\n",
                        pid, errno, strerror(errno));
                gone = 1;
                break;
            }
            if (WIFEXITED(st) || WIFSIGNALED(st)) { gone = 1; dead = 1; break; }
            if (!WIFSTOPPED(st)) continue;

            int sig = WSTOPSIG(st);
            if (sig == (SIGTRAP | 0x80)) {
                struct user_pt_regs regs;
                if (regs_read(pid, &regs) != 0) {
                    fprintf(stderr, "[hook] GETREGSET pid=%d failed errno=%d (%s)\n",
                            pid, errno, strerror(errno));
                    gone = 1;
                    break;
                }
                if (!in_sys) {
                    long nr = (long)regs.regs[8];
                    unsigned int cmd = (unsigned int)regs.regs[1];
                    int hit = 0;
                    if (nr == 29) {
                        note_cmd(cmd);
                        int em = effective_mode_snapshot();
                        if (cmd == 0xC1387612u || cmd == 0xC020760Cu) {
                            // 官方下发：只有“光环开着 + block 调试”才拦；
                            // 光环关闭（含 stage 关闭）一律放行，官方灯效必须可用。
                            if (g_block_set && em != 11) {
                                hit = 1;
                            } else {
                                // 只有真正放行的 SET 才记录，供 1.5s 自停保护使用；
                                // 被 block 拦下的 SET 不该让之后的 STOP 被误拦。
                                g_last_sys_set = now_ms();
                            }
                        } else if (cmd == 0x760fu) {
                            if (em != 11) {
                                hit = 1;                       // 我们的效果在播，保护它
                            } else {
                                // App 是关闭的，灯归官方：
                                // 紧跟它自己 SET 的 stop 是播完自停 -> 拦，保住效果；
                                // 隔得久的 stop 是拔电/关开关的收场 -> 放行
                                hit = ((now_ms() - g_last_sys_set) < 1500) ? 1 : 0;
                            }
                        }
                    }
                    if (hit) {
                        // 把这次 ioctl 的 fd 参数改成 0（无效），让它直接失败。
                        // 灯只认执行器直发的 /dev/vlight；block 只在光环开启时适用，
                        // 关闭光环后官方 SET/EFF 必须放行。
                        regs.regs[1] = 0;
                        if (regs_write(pid, &regs) != 0) {
                            fprintf(stderr, "[hook] SETREGSET pid=%d failed errno=%d (%s) cmd=0x%x\n",
                                    pid, errno, strerror(errno), cmd);
                        } else {
                            g_blocked++;
                            if ((g_blocked & 31u) == 1u)
                                fprintf(stderr, "[hook] blocked external ioctl cmd=0x%x total=%lu\n",
                                        cmd, (unsigned long)g_blocked);
                        }
                    }
                    in_sys = 1;
                } else {
                    in_sys = 0;
                }
            }
            int deliver = 0;
            if (sig != (SIGTRAP | 0x80) && sig != SIGSTOP && sig != SIGTRAP) deliver = sig;
            if (ptrace(PTRACE_SYSCALL, pid, NULL, (void *)(long)deliver) != 0) {
                fprintf(stderr, "[hook] PTRACE_SYSCALL pid=%d failed errno=%d (%s)\n",
                        pid, errno, strerror(errno));
                gone = 1;
                break;
            }
        }
        // 任何异常出口只要目标还活着、还在跟踪关系里，都必须 DETACH，否则 vlight-service 会一直停着
        if (!dead) {
            if (ptrace(PTRACE_DETACH, pid, NULL, NULL) != 0)
                fprintf(stderr, "[hook] detach pid=%d failed errno=%d (%s)\n",
                        pid, errno, strerror(errno));
        }
        g_attached = 0;
        fprintf(stderr, "[hook] service lost, reconnecting...\n");
        pid = -1;
        usleep(1000000);
    }

    g_stop = 1;
    if (have_watcher) pthread_join(tw, NULL);
    if (g_fd >= 0) close(g_fd);
    if (g_lock_fd >= 0) close(g_lock_fd);
    return 0;
}

# Monster Halo（com.monsterhalo.pub）APK 技术原理解析

> 说明：下文里的路径均为**仓库相对路径**（如 `app/`、`src/`、`docs/`）。本文以对外版（包名 `com.monsterhalo.pub`、执行器 `halo_hook_pub`）为例。

> 写于 2026-12-18 · 对应 versionName 21.17 / versionCode 222
> 配套执行器：halo_hook_pub（v15 逻辑）
> 设备：iQOO 13（V2408A）

---

## 一、一句话

**APK 是个纯参数面板，一个像素都不碰硬件。**

它只做三件事：把用户在界面上的操作写进 `SharedPreferences`、读一个状态文件、画一张示意预览图。
真正控制灯的是 root 侧那个 C 写的执行器 `halo_hook_pub`——它轮询 prefs、直接给 `/dev/vlight` 发 312 字节 ioctl、并用 ptrace 拦住官方 HAL 的 stop。

所以"APK 的实现原理"必须连执行器一起讲，否则只讲了一半。

---

## 二、系统全图

```
┌─────────────────────────────────────────────────────┐
│  com.monsterhalo.pub（本 APK，普通 App，无 root）            │
│                                                     │
│  MainActivity                                        │
│   ├─ 效果/颜色/速度/多段 UI                      │
│   ├─ HaloPreview  官方后盖图 + 四段光环遮罩           │
│   ├─ ColorPicker / HueWheel  四灯取色                 │
│   └─ load()/save() → SharedPreferences               │
│                                                     │
│  写：/data/user/0/com.monsterhalo.pub/shared_prefs/halo.xml │
│  读：.../files/halo_status.json（判在线）             │
└──────────────────────┬──────────────────────────────┘
                       │ 只有文件，没有 Binder/root
                       ▼
┌─────────────────────────────────────────────────────┐
│  halo_hook_pub（root 原生进程，静态 aarch64）            │
│                                                     │
│  watcher 线程                                        │
│    stat(prefs) 150ms → 变化 → 300ms 防抖 → 读 XML     │
│    → 指纹去重 → apply_light()                        │
│    → 多段到点切段                                     │
│    → 每 2s 写 halo_status.json                       │
│                                                     │
│  apply_light()                                       │
│    open(/dev/vlight) → ioctl(CMD_SET, 312 字节)       │
│                                                     │
│  ptrace 主循环                                        │
│    PTRACE_ATTACH vlight-service                      │
│    PTRACE_SYSCALL → 匹配 ioctl 的 cmd → 吞掉          │
└──────────────────────┬──────────────────────────────┘
                       ▼
              /dev/vlight（aw22xxx LED 驱动）
                       ▼
                   后盖四颗灯
```

两个进程之间唯一的通信介质是 **SharedPreferences 文件**。App 没有 root，打不开 `/dev/vlight`；执行器有 root，但不负责交互。这是整套设计的核心分工。

---

## 三、为什么会走到这条路

### 3.1 目标

1. 四颗灯**各自独立**的颜色；
2. 节奏（周期）自定义；
3. 多段编排，到点自动切换；
4. 常驻、不依赖 App 开着。

### 3.2 官方接口做不到

- 官方的 `vivo_light_service`（`vivo.app.vivolight.IVivoLightManager`）和 `startLightJson` 只支持**整套效果模板**，颜色是整环同色或官方预设渐变，没有四灯独立通道；
- Android 标准的 `android.hardware.lights.ILightsManager`：早期版本曾声明 `android.permission.LIGHTS` 试过，但后盖光环没有注册进这个框架，拿不到；该权限已从清单删除。

### 3.3 只有 `/dev/vlight` 能给到四灯

四灯独立的能力只存在于这个字符设备的 ioctl 里（312 字节结构，见第五节）。而 `/dev/vlight` 是 root-only——**普通 App 根本打不开**。

### 3.4 还需要一个人"看着"官方 HAL

这是最容易被误解的一点。驱动本身没问题，问题是 **vivo 的 HAL 下发效果后 0.82 秒会自己调一次 stopLight（`0x760f`）**——因为它随后去查周期失败了，就把灯关了。这就是所有"2 秒自灭"的来源。

所以光有 root 还不够，还得有一个进程 `PTRACE_ATTACH` 到 `vlight-service` 上，在 syscall 层把这个 stop 吞掉。

### 3.5 结论

> App 出参数 → root 执行器出权限和 312 字节 → ptrace 保住灯不被 HAL 关掉
> → 状态文件让 App 知道它还活着。

每一环都对应一个绕不过去的限制。

---

## 四、APK 本体

### 4.1 构建

`build-pub.sh` 七步，全手工，不用 Gradle：

| 步骤 | 做什么 |
|---|---|
| 1 | `aapt2 compile` 编 res |
| 2 | `aapt2 link` 链接资源 + 清单 + assets，生成 `base.apk` 和 `R.java` |
| 3 | `javac -source 8 -target 8` 编所有 Java（bootclasspath 指向 android-37 的 android.jar） |
| 4 | `d8` 转 dex（**必须 build-tools 35 的 d8**，34 的 d8 编反编译源码会 NPE） |
| 5 | 把 classes.dex 塞进 apk |
| 6 | `zipalign` |
| 7 | `apksigner` 签名（keystore 由 `KS` 指定，仓库不含） |

关键参数：
- `--min-sdk-version 26` / `--target-sdk-version 37`
- `--version-code 222` / `--version-name 21.17`
- 签名 v1 + v2（apksigner 默认还会带 v3）
- `build-hook.sh` 编译后会检查 ELF 架构，x86 结果不会覆盖执行器资产

targetSdk 37 适配核对：Manifest 只有一个 Activity 且已声明 `android:exported="true"`；没有 PendingIntent、Receiver/Service/Provider；不需要新增权限，只保留 `VIBRATE`。Android 15+ 的强制 edge-to-edge 由 `MainActivity` 的 `WindowInsets` 监听处理，把状态栏、导航栏和挖孔区域从内容区让开。

> `HaloPreview` 的动画是示意动画，不是硬件回读：模式 1–4 实际都是 type 3 渐变（只改周期），模式 5/6 都是 type 5 流光。

**安装必须先拷到 `/data/local/tmp`**——从 `/sdcard` 直接 `pm install` 会因为 system_server 对 fuse 没权限而失败：

```bash
cp HaloControlPub.apk /data/local/tmp/h.apk
pm install -r -t /data/local/tmp/h.apk
```

### 4.2 代码结构

```
app/java/com/monsterhalo/
├─ MainActivity.java   约 1960 行，界面 + 数据层
├─ Ui.java             视觉底座：颜色、卡片、滑杆、色环、按钮
├─ HaloPreview.java    后盖示意预览（抠图 + 四段遮罩 + 动画）
├─ ToggleView.java     自绘开关（粉紫渐变胶囊）
├─ ColorPicker.java    取色弹窗
├─ HueWheel.java       二维色轮（逐像素生成位图）
├─ ColorMap.java / Fx.java / Haptics.java
└─ RootHook.java       一键启动 / 停止执行器

app/assets/
├─ halo_phone.png      官方后盖图（460×434，透明底）
└─ halo_ring0..3.png   官方光环四段遮罩（同尺寸）
```

### 4.3 界面：全代码构建，没有 XML 布局

`MainActivity.onCreate()` 里用代码搭 ScrollView → LinearLayout → 各卡片。所有圆角、描边、渐变都用 `GradientDrawable` 现场生成。

`Ui.java` 是统一的"视觉底座"，核心是这些常量：

```java
BG      = 0xFF060608   // 底色，比官方更黑
CARD    = 0xFF111114   // 卡片
CARD_HI = 0xFF1B1B21
TEXT    = 0xFFF2F2F5
SUB     = 0xFF8C8C95
PINK    = 0xFFFF3D8B   // 品牌强调色（粉→紫→青渐变）
PURPLE  = 0xFFA05CFF
CYAN    = 0xFF29E0FF
GREEN   = 0xFF3DDC84
```

卡片统一 26dp 圆角 + 8% 白描边（`0x14FFFFFF`）。标题 `Monster Halo` 用 `LinearGradient` 刷粉→紫→青。

自绘开关 `ToggleView`：58×34dp 胶囊，开=粉紫渐变、关=深灰，220ms 缓动，拇指白圆带投影；重写 `onMeasure` 给固定尺寸，`onDraw` 自己画。

滑杆 `Ui.slider()`：
- 轨道是 `LayerDrawable`：底轨 `0xFF23232A` + `ClipDrawable` 包粉紫渐变填充
- thumb 是 `GradientDrawable` 椭圆，白芯 + 粉色描边，`setSize(26dp, 26dp)` **必须设 intrinsic size**（用 `LayerDrawable` 做 thumb 时它没有 intrinsic，SeekBar 量不到尺寸就整根不画——这是之前的 bug）
- 触摸区 `setMinimumHeight(48dp)`，上下 10dp padding 防裁切

### 4.4 示意预览 HaloPreview（APK 里最有意思的部分）

**素材来源**：不再手搓矢量，直接从官方「气氛光效」页面截图里 1:1 抠像素。

| 文件 | 内容 |
|---|---|
| `halo_phone.png` | 机身 + 相机模组 + 四摄，460×434，透明底（泛洪抠掉卡片背景） |
| `halo_ring0..3.png` | 官方光环按**上/右/下/左**四段切开，白色 + alpha，含官方光晕 |

环的四段是这样切出来的：对每个像素算它相对环中心 `(180.5, 182)` 的角度，四个方向各给一个 `cos²` 权重并归一化，段间自动羽化。App 里给每段套一个 `PorterDuffColorFilter`，颜色就是四灯色，alpha 由当前模式算。

**几何**（全部照官方卡片比例）：

```java
CARD_RATIO = 2.12f;   // 官方卡片 1028×485，视图高 = 宽 / 2.12
BODY_W     = 0.4475f; // 机身宽 / 卡片宽
BODY_TOP   = 0.105f;  // 机身顶 / 卡片高
SRC_W = 460, SRC_H = 434
```

`onMeasure` 让视图高 = 宽 / 2.12；`onSizeChanged` 里算目标矩形，等比缩放素材。环中心和平滑触控点也一起换算。

**动画**：一个 `ValueAnimator` 无限循环，每帧 `invalidate()`，`amps()` 按当前模式和耗时算四个 0~1 的亮度：

| 模式 | 算法 |
|---|---|
| 0 常亮 | 全部 1 |
| 1–4 | 同一种渐变：`0.16 + 0.84 * (0.5 - 0.5·cos(2πph))`，只是周期不同 |
| 5/6 | 同一种流光：每段相位错 0.25，`cos` 亮区沿环滑动 |
| 11 关闭 | 全 0 |

周期：模式 2 固定 1.2s、3 固定 0.9s、4 固定 0.5s，其余用 `speed_ms`。每段结果再乘 `bright[i]/100`。

> 模式名 2/3/4 的“心跳/脉冲/闪烁”是界面历史名称，实际硬件都是 type 3 渐变；预览与执行器模板一致，不是硬件回读。
>
> 选中官方 WorkMode 覆盖时，预览仍按当前基础效果模式播放，不代表官方 type 的真实动画。

**点击**：`onTouchEvent` 算手指相对环中心的方向，映射到上/右/下/左四段，回调 `OnLamp` → 打开该灯的取色盘。

**素材加载**：`getAssets().open("halo_phone.png")` → `BitmapFactory.decodeStream`。加载失败时退回画一个圆角矩形，不崩。

### 4.5 数据层：SharedPreferences 协议

**prefs 文件**：`/data/user/0/com.monsterhalo.pub/shared_prefs/halo.xml`

当前 App 写的键：

| 键 | 含义 |
|---|---|
| `mode` | 效果编号（0/1/2/3/4/5/6/11） |
| `last_mode` | 关灯前最后一个效果，用来恢复 |
| `speed_ms` | 周期（300–10000 ms） |
| `t1` `t3` | 兼容键，执行器读，等于 speed_ms |
| `amp` | 幅度 0–100（本版界面无控件，保留兼容） |
| `bright` | 总亮度 1–100（界面有滑块） |
| `b0`–`b3` | 四灯各自亮度 1–100 |
| `p0`–`p3` | 四灯 ARGB 颜色 |
| `u18` | 驱动周期叠加（0–3000 ms） |
| `work_mode_on` | 官方 type 覆盖开关（1 开 / 0 关，默认关） |
| `work_mode` | 官方 WorkMode 编号（0–10） |
| `work_mode_name_0`…`work_mode_name_10` | 开发界面里各 type 的名称，默认 `Type 0`…`Type 10` |
| `work_timing_0`…`work_timing_10` | 该 type 的四灯自定义时序，四段 `t1,t2,t3,t4,u18` 用分号隔开；键存在即表示生成模块 |
| `module_order` | 效果区模块顺序，逗号分隔；`p<mode>` 是预设，`w<type>` 是自定义 Type 模块 |
| `stages` | 多段，`mode:6位十六进制颜色:ms;...` |
| `stage_loop` | 是否循环 |
| `stage_on` | 多段总开关（1 开 / 0 暂停）；手动选效果或开始试听时 App 会自动暂停多段 |

> 旧版还留下 `scene_on` `call_*` `chg_*` `mus_*` `game_*` `on` `effect` `hue` `sat` 等场景键，当前版本不读不写，执行器也不看。

**保存**：`save()` 不直接写，250ms 防抖后 `doSave()` 一次性 `commit()`，避免拖动滑杆时把文件刷爆。

**加载**：`load()` 防御性 clamp——mode 不在表里就归 0；周期 <300 回默认、>10000 截断；亮度夹 1–100；amp 夹 0–100。加载时先填入测试时序（灯 1–4 的 `t1`–`t4` 为 250/500/750/1000，`u18=0`），再用 `work_timing_<type>` 覆盖；解析成功的 type 标记为有自定义模块。

**多段序列化**：`stages` 字符串，如 `1:FF00AA:2000;5:00FFEE:4000`。执行器用 `strtok_r(";")` + `sscanf("%d:%lx:%d")` 解析。

**效果表**：

```java
EFF_MODE = {0, 1, 2, 3, 4, 5, 6, 11};
EFF_NAME = {"常亮","呼吸","心跳","脉冲","闪烁","流光","跑马","关闭"};
EFF_DESC = {"恒亮","明暗","双跳","闪光","频闪","相位","绕圈","全灭"};
```

### 4.6 交互流程

- **效果网格**：网格按 `module_order` 排列，`p<mode>` 是原预设，`w<type>` 是自定义模块；全部使用同款单元格。点预设 → `workModeOn=false`、`mode=<mode>`、`save()`、`refreshAll()`；点自定义模块 → 选中对应官方 type。有多段时会先自动暂停多段。长按任意模块可上移、下移、移到最前/最后或删除；删除当前模块时会尝试选第一个剩余的非关闭模块。选择列表底部「恢复默认模块」会把 8 个预设补回并把顺序重置为预设在前、自定义在后。
- **官方 type 开发界面**：点“+”后先列出 Type 0–10，默认名称 `Type 0`…`Type 10`；提示写明这些编号从官方接口扒出、开发者没有逐一试过、可自行探索，并新增“由于驱动问题，不同的 type 接口可能表现出一样的效果”。点一个 Type 进入模块编辑，不再直接切换。
- **模块编辑/保存**：模块编辑里有名称输入框和四灯滑块（0.05–10.00 秒、步长 0.05 秒；默认 0.25/0.50/0.75/1.00 秒）。可以不改名称、不改滑块，直接点一次「保存」；保存后写入 `work_timing_<type>`、把 `w<type>` 加到 `module_order`（没有则追加）、关闭两个弹窗并自动选中/应用该模块。滑块写入每灯 `t1=t2=t3=t4`、`u18=0`。编辑已有模块时「保存」是更新而不是重复添加；编辑里也可以移除模块。每个 type 仍只对应一个模块。
- **总开关**：开=恢复 `last_mode`，关=`mode=11` 并记下 `last_mode`；关灯会停止试听
- **色环**：`buildLamps()` 生成 4 个 `TextView`，背景是"外环描边 + 内芯实色"的 LayerDrawable；点击 → `ColorPicker`
- **多段**：时间轴色条按毫秒比例分宽，点行进 `AlertDialog` 编辑（效果/时长/颜色），✕ 删除；右上「多段 · 开/关」是总开关，「循环 · 开/关」控制一轮还是反复
- **试听**：`tourStep` 每 3.5s 切换一个效果并写 prefs；开始试听会暂停多段，关灯/切后台会停止
- **亮度**：`bright` 滑块统一改四灯亮度（`b0`–`b3`），拖动即时下发
- **高级参数**：周期微调 + u18 叠加

`refreshAll()` 是统一刷新口：预览 `setState(cols, bright, mode, periodMs)`、开关状态、效果高亮、色环、速度/亮度标签、多段列表。

> 本版**有亮度滑块**（v21.5 起恢复）；幅度控件仍未放出来。v21.3 起执行器指纹包含 `amp`/`b0`–`b3`/`u18`，亮度改动会立即下发。v21.12 起指纹也包含官方 type 开关和编号。

### 4.7 在线状态

App 每 2 秒读 `getExternalFilesDir()/halo_status.json`：

- 文件 **mtime < 8 秒** 且 `"attached":1`：`"apply_ok":1` → 绿点「已连接」；`"apply_ok":0` → 琥珀点「已连接 · 未生效」
- 文件新鲜但没有 `attached` 字段（老执行器）：琥珀点「旧执行器 · 未验证」，不再显示“已连接”
- 否则 → 灰点「未连接」

执行器每 2 秒写这个文件；`attached` 表示是否真的 ptrace 接管了 `vlight-service`，`apply_ok` 表示最近一次下发是否成功，`type` 是最近一次实际下发的 312 type，`errno` / `pid` / `fw` / `last_ok` 用于排查。

状态文件内容：

```json
{"scene":"idle","mode":6,"type":5,"stages":0,"attached":1,"apply_ok":1,"errno":0,"pid":12345,"fw":"PD2408D_A_17.2.13.3.W10","last_ok":181533200,"ts":181533231}
```

---

## 五、执行器 halo_hook_pub

### 5.1 启动

```bash
cd /data/adb/monster_halo_pub
setsid ./halo_hook_pub >hook17.log 2>&1 </dev/null &
```

静态编译，无依赖。root 来自临时内核 root（KernelSU），**重启即丢**，所以每次重启后要重新授权、再点一次「一键启动」。

启动时会申请 `/data/local/tmp/monster_halo.lock` 单实例锁；已有执行器时新进程会退出。正常退出由内核释放锁；锁文件本身会保留。

`halo_hook_pub` 由 App 的「一键启动」自动部署到 `/data/adb/monster_halo_pub/` 并拉起（见 `RootHook.java`），不依赖自启模块。一键启动前会检查 `halo_hook17`；自用版执行器在运行时，对外版会拒绝启动，避免两个拦截器同时存在。

### 5.2 轮询

watcher 线程：

1. `usleep(150000)`（150ms 一轮）
2. `stat(prefs)` 比对 `mtime + size + inode`，有变化就置 pending
3. pending 后等 300ms 防抖
4. `load_prefs_once()` 读 XML、解析所有字段
5. `apply_effective()` 算指纹（tag|mode|四色|period|b0-b3|amp|u18|wm=开关:type|wt=开关和四灯时序），和上次一样就直接 return（**绝不重复下发**）
6. 多段：`stages` 字符串变化时复位索引/计时；`stage_on` 开且 `mode_code != 11` 时按 `st_ms` 到点切下一段；`stage_loop=0` 走完一轮停在最后一段
7. 每 2 秒 `write_status()`

**为什么去重**：每次 SET 都会触发驱动 `cancel_work_sync + aw22xxx_led_init`，重复下发会出现 16ms 的过渡闪。

### 5.3 模式 → 312 参数

312 字节布局：

```
+0    uint32 type
+4    uint32 count = 4
+8    4 × 28 字节，每灯：
         +0  idx
         +4  ARGB
         +8  t1
         +12 t2
         +16 t3
         +20 t4
         +24 u18
+288  uint32 totalTime
+292  uint32 repeat
```

下发：`ioctl(fd, 0xc1387612, buf)`。`0xc1387612` = `CMD_SET`。

| App mode | 名称 | 312 参数 |
|---|---|---|
| 0 | 常亮 | type 0，t=1000,0,1000,0，tt=0x7FFFFFFF |
| 1 | 呼吸 | type 3，t = period/4 ×4 |
| 2 | 心跳 | type 3，p=1200 等分 |
| 3 | 脉冲 | type 3，p=900 等分 |
| 4 | 闪烁 | type 3，p=500 等分 |
| 5 | 流光 | type 5，t=0,period,0,0，tt=0 |
| 6 | 跑马 | type 5（同流光，靠 period 区分） |
| 11 | 关闭 | type 0 全 0 + 直发 CMD_STOP |

时间参数是**原始毫秒**，不是 Q8（乘 256 会变成 128 秒渐亮，黑得看不见）。

原有效果实际只使用 0、3、5 这三个 type：常亮用 0，呼吸/心跳/脉冲/闪烁用 3，流光/跑马用 5；关闭是 type 0 全零再发 `CMD_STOP`。其它编号通过下面的开发界面覆盖使用，不会改动这 8 个预设的映射。

### 5.3.1 官方 WorkMode 0–10

设备 vendor HAL 的 `vendor.vivo.hardware.vlight.WorkMode` 枚举有 11 个编号：

| type | 官方枚举常量 |
|---|---|
| 0 | FLASH |
| 1 | BREATH |
| 2 | CONSTANT |
| 3 | FLASH_CYCLE |
| 4 | BREATH_CYCLE |
| 5 | MARQUEE |
| 6 | MARQUEE_CYCLE |
| 7 | FLOWING |
| 8 | FLOWING_CYCLE |
| 9 | LASER |
| 10 | LASER_CYCLE |

这些编号是从官方 HAL 枚举里扒出来的；只确认存在这些模式，没有逐一做严谨对比测试。枚举常量名是官方内部命名，不等于 App 现有视觉名称，例如现有“常亮”固定使用 type 0，而枚举 0 叫 `FLASH`。

App 的“效果”卡片里有“+”方框，点开后先列出 Type 0–Type 10。提示写明这些 type 从官方接口扒出、开发者没有逐一试过、可自行探索，也写明“由于驱动问题，不同的 type 接口可能表现出一样的效果”。点一个 Type 进入模块编辑，不再直接切换；页面里改名称、拖四灯滑块或完全不改，最后必须点一次「保存」。

模块编辑保存时：名称写入 `work_mode_name_<type>`；四灯各取滑块值，写入每灯 `t1=t2=t3=t4`、`u18=0`，存成 `work_timing_<type>`；把 `w<type>` 追加到 `module_order`（已有则不重复）；关闭编辑和选择两个弹窗，自动选中并应用这个模块。每个 type 仍只对应一个模块，再改是更新。模块网格里的所有模块都可以长按上移、下移、移到最前/最后或删除；原 8 个预设也在这套顺序里，选择列表底部可恢复默认顺序。删除当前模块会找第一个剩余的非关闭模块顶上；如果列表为空则回到关闭状态。

选中模块后 App 写 `work_mode_on`、`work_mode` 和对应的 `work_timing_<type>`。执行器使用该 type 和四灯时序，`totalTime=0x7FFFFFFF`、`repeat=-1`，速度滑杆和全局 `u18` 不参与实际下发。颜色、亮度仍按当前选择。旧版可能遗留“选了 type 但没有保存模块”的状态，此时执行器仍按旧逻辑只替换 type、沿用基础效果时间模板；新界面不再产生这种状态。覆盖期间执行器忽略多段；App 在选中 type/模块时会暂停多段，选择原有效果或启用多段会退出覆盖。预览仍然按基础效果模式播放，不代表官方 type 的真实动画。

### 5.4 亮度与颜色

- 颜色是 ARGB，**A 通道就是亮度**
- 先按 `bright[i]/100` 缩放 A，再按 `amp/100` 缩放
- 最后每通道压到 **200**：满值 255 会触发驱动 `pwm_x over 0xff`，芯片反而把通道压暗
- 亮度值 0 在执行器里表示"不缩放"

### 5.5 ptrace

执行器主循环：

1. `PTRACE_ATTACH` 到 `vendor.vivo.hardware.vlight-service`
2. `PTRACE_O_TRACESYSGOOD` + `PTRACE_SYSCALL`
3. 每条 syscall 进出都停：读 `user_pt_regs`
4. arm64 的 syscall 号在 `x8`（`regs.regs[8]`），**ioctl = 29**
5. ioctl 的 cmd 在 `x1`（`regs.regs[1]`）
6. 如果 cmd 是需要吞的命令，就把 `regs[1]` 改成 0，`PTRACE_SETREGSET` 写回 → 这次 ioctl 参数非法，直接失败

要吞的命令（按当前有效 mode 判断：mode=11 包括多段里的“关闭”阶段；官方 WorkMode 覆盖时不取多段 stage）：

| 命令 | 什么时候吞 |
|---|---|
| `0x760f` | 仅在光环开启时吞（保护我们的效果）；关闭光环（含多段关闭阶段）时完全放行，让官方 UI 能正常关掉官方灯效 |
| `0xc1387612` | 仅 `filter=block` 且光环开启时；关闭光环后一律放行 |
| `0xc020760c` | 同上，仅 `filter=block` 且光环开启时 |

**只拦 vlight-service 的调用**——执行器自己直发 `/dev/vlight` 不经过它，完全不受影响。

### 5.6 filter 开关

一个文件决定拦多少：

```bash
/data/adb/monster_halo_pub/filter
```

| 内容 | 行为 |
|---|---|
| `pass-system`（默认） | 光环开启时吞 STOP；关闭光环后官方 SET/EFF/STOP 全部放行，官方氛围光效能正常关闭。 |
| `block` | 只在光环开启时 STOP + SET + EFF 全吞；关闭光环后官方 SET/EFF/STOP 全部放行，不会锁死系统灯效。 |

执行器启动时读一次。切换后要重启执行器；正常退出用 SIGTERM，让主线程 DETACH，不要用 `kill -9` 当常规步骤：

```bash
echo block > /data/adb/monster_halo_pub/filter
for p in $(pidof halo_hook_pub); do kill $p; done
sleep 2
cd /data/adb/monster_halo_pub && setsid ./halo_hook_pub >hook17.log 2>&1 </dev/null &
```

### 5.7 状态回写

每 2 秒写 `/storage/emulated/0/Android/data/com.monsterhalo.pub/files/halo_status.json`：

```json
{"scene":"idle","mode":6,"type":5,"stages":0,"attached":1,"apply_ok":1,"errno":0,"pid":12345,"fw":"PD2408D_A_17.2.13.3.W10","last_ok":181533200,"ts":181533231}
```

先写 `.tmp` 再 `rename`，避免 App 读到半个文件。

---

## 六、一次点击的完整时序

以"用户点『流光』"为例：

```
1. MainActivity 点击 → mode = 5
2. save()  → 250ms 后 doSave()
3. SharedPreferences 写入 mode/speed_ms/p0-p3/... → halo.xml mtime 变化
4. watcher：150ms 轮询发现变化 → 300ms 防抖
5. load_prefs_once() 读 XML
6. apply_effective()：指纹变化 → apply_light(5, cols, period)
7. open(/dev/vlight) → 填 312 字节 → ioctl(0xc1387612)
8. 驱动收到 type 5 → flowing_effect_play → 相位表 → 灯流动
9. 0.82s 后 HAL 调 stopLight(0x760f) → 被 ptrace 改成 cmd=0 → 失败
10. 灯继续流动
11. 2s 后 write_status() → halo_status.json 写入 attached=1 并更新 mtime
12. App 2s 轮询看到新 mtime + attached=1 → 显示「已连接」
```

反过来，App 关掉时：`mode=11` → 执行器发 type 0 全 0 + `CMD_STOP` → 灯灭。

---

## 七、关键约束（红线）

这些不是建议，是**不可违反**：

| 禁止 | 后果 |
|---|---|
| 写 `/dev/block/*`、`rm -rf /data*`、remount rw | 硬砖，无救 |
| 重启/关机 | 临时 root 掉，很多活干不了 |
| 读 `/sys/class/leds/aw22xxx_led/reg` | `reg_show` 有 bug，读一次打乱芯片（灯乱/灭） |
| 写 `0x05 / 0x0E` 寄存器 | 电源/保护，**上次过流硬重启**（文档第 17 行） |
| kill `vlight-service`、unbind 灯驱动 | 丢状态 |
| 传超范围参数 | brightness ≤ 100，312 通道压 200 |
| 跑 frida-server | 会 setenforce 0 跑死系统 → 强制重启 → 掉 root |

执行器当前只碰：
- `/sys/class/leds/aw22xxx_led/effect`（读到 0x00 才写 1，写完回读）
- `/dev/vlight` 的 312 ioctl
- prefs / 状态文件

**没有**写 0x05/0x0E、没有读 reg、没有写分区、没有 kill 服务。

---

## 八、已知限制

- 官方 WorkMode 0–10 只确认编号存在，没有逐一做严谨对比测试；有自定义时序时按逐灯时序下发，实际表现以设备为准
- 模块顺序和删除只影响主效果网格；多段编排和“试听全部效果”仍按原有 8 个预设工作
- 每个官方 type 只对应一个自定义模块；再次保存是更新
- 时序滑块统一写入每灯 `t1=t2=t3=t4`、`u18=0`
- 官方 type 的预览仍按基础效果模式播放，不代表官方类型真实动画
- 流光各 period 的观感没逐个校准（相位表来自官方抓包，能流动，但周期不同观感不同）
- 多段长时间循环没有做过 24h 稳定性测试
- 状态文件依赖执行器在跑；执行器被杀就显示"未连接"
- 系统光效总开关是单独一套（`vivo_rear_lighting_effects_state`），和官方页面那个开关不是一回事
- 临时 root：重启后要手动拉起执行器
- 安装必须走 `/data/local/tmp`，不能从 `/sdcard` 直接装

---

## 九、文件清单

| 路径 | 说明 |
|---|---|
| `app/java/com/monsterhalo/MainActivity.java` | 界面 + 数据层 |
| `app/java/com/monsterhalo/Ui.java` | 视觉底座 |
| `app/java/com/monsterhalo/HaloPreview.java` | 后盖预览 |
| `app/java/com/monsterhalo/ToggleView.java` | 自绘开关 |
| `app/assets/halo_phone.png` | 官方后盖底图 |
| `app/assets/halo_ring0..3.png` | 官方光环四段遮罩 |
| `build-pub.sh` | 构建脚本 |
| `HaloControlPub.apk` | 构建产物 |
| `src/halo_hook_pub.c` | 执行器源码 |
| `halo_hook_pub` | 执行器产物（自行编译生成，APK 内为 `app/assets/halo_hook_pub`） |
| `/data/adb/monster_halo_pub/halo_hook_pub` | 设备上的执行器 |
| `/data/adb/monster_halo_pub/hook17.log` | 执行器日志 |
| `/data/adb/monster_halo_pub/filter` | 拦截开关（pass-system / block） |
| `/data/local/tmp/monster_halo.lock` | 单实例锁（进程退出由内核释放，文件会保留） |
| `/storage/emulated/0/Android/data/com.monsterhalo.pub/files/halo_status.json` | 状态文件 |
| `HaloControlPub.apk`（或自行构建的 APK） | 安装包 |

---

## 十、一句话总结

**APK 是遥控器，执行器是手，SharedPreferences 是那根线，312 字节是灯听得懂的方言，ptrace 是按住官方 HAL 不让它关灯的那只手。**

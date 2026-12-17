> **玩机小白，有漏洞勿喷 😂**

<h1 align="center">Monster Halo</h1>

<p align="center">
  <img src="assets/limit-badge.svg" alt="⚠️ 仅限 iQOO 13（V2408A） · Android 17 / PD2408D_A_17.2.13.3.W10">
</p>

<p align="center"><b>把光环的控制权还给用户。</b></p>

> # ⚠️ 红色警告：仅限 iQOO 13（V2408A）
> ## ⚠️ 仅在这一个系统版本上测过：**Android 17 / PD2408D_A_17.2.13.3.W10**
> 其它机型、其它系统版本一律未验证。装错版本不会变砖，但大概率灯不亮。

---

## 这是什么

iQOO 13 后盖 Monster Halo 光环的控制台。App 负责界面和参数，root 执行器负责实际控制灯。

```
App (无 root)  --写-->  SharedPreferences
                              ↓ 轮询
         halo_hook_pub (root)  --ioctl 312 字节-->  /dev/vlight
                              ↓ ptrace
                     vlight-service（被拦截）
```

> 执行器目前只 ptrace 附加 `vlight-service` 的主线程；本机实测该服务只有一个线程。若以后它改为从其它线程下发停止命令，需要扩展为多线程跟踪。

> 界面上的光环预览是示意动画，不是硬件回读。模式 1–4 实际都是 type 3 渐变（只改周期），模式 5/6 都是 type 5 流光；预览已按这个模板画。

## 已验证环境（唯一）

| 项 | 值 |
|---|---|
| 机型 | iQOO 13（**V2408A**） |
| 系统 | OriginOS 17.0 / **Android 17** |
| 版本号 | **PD2408D_A_17.2.13.3.W10** |
| root | KernelSU 临时内核 root |
| 执行器 | `halo_hook_pub`（对外版） |

## 已知不兼容

- **iQOO 13 的 Android 15**（`PD2408_A_15.0.26.0.W10.V000L1`）：它的灯驱动走 `aw2027` 分支，不认 `0xC1387612`，`ioctl` 返回 `EPERM`，**实测不可用**。
- 任何其它机型 / 系统版本：**未测试**。

## 启动前检查

- **机型不是 iQOO 13（V2408A）**：App 直接拒绝启动；执行器 C 侧也会读取 `ro.product.model`，不匹配就退出。
- **Android 17**：允许（具体系统号不同也允许尝试）。
- **其它 Android 版本（Android 15/16 等）**：弹提示“可能不会成功”，确认后仍可继续尝试。

## 用法

1. 装 `HaloControlPub.apk`（仓库内已附）
2. 打开 App → 点「**一键启动**」→ 在面具里点允许
3. 选效果、调颜色和亮度

> 临时 root 重启会丢。重启后要重新授权 + 再点一次一键启动。
> 只有更换执行器版本或一键启动失败时，才需要点顶部「重装 / 重启执行器」。
> 一键启动不会覆盖已经存在的 `/data/adb/monster_halo_pub/filter`；只有文件不存在时才写默认值 `pass-system`。
> `filter` 里的 `block` 只在光环开启时全拦；关闭光环后官方 SET/EFF 仍会放行，不会把系统官方灯效锁死。
> `halo_hook17`（自用版）和 `halo_hook_pub` 不能同时运行；对外版一键启动会检查，如果检测到 `halo_hook17` 会拒绝启动。

## 目录

| 路径 | 说明 |
|---|---|
| `app/` | 对外版 Android 源码（包名 `com.dsh.halo.pub`） |
| `app/assets/` | 官方后盖图 + 四段光环遮罩 + 预编译的 `halo_hook_pub`（由 `src/halo_hook_pub.c` 编译） |
| `src/halo_hook_pub.c` | 对外版执行器源码 |
| `src/halo_hook17.c` | 自用版执行器源码 |
| `docs/` | 技术原理解析（312 协议、ptrace、prefs 等） |
| `build-pub.sh` | 构建 APK（对外版） |
| `build-hook.sh` | 从源码编译执行器（需要 aarch64 工具链） |

## 构建

脚本用的是**仓库自己的相对路径**，不写死任何本机目录。

需要：JDK（`javac` / `java`）、Android SDK（**platform 34** + **build-tools 35**，d8 必须是 35）、`zip`、**你自己的 keystore**（仓库里不含签名密钥）。

```bash
# 1. 没有 keystore 就先生成一个（密码自己定）
keytool -genkey -v -keystore keystore.jks -alias halo \
  -keyalg RSA -keysize 2048 -validity 10000

# 2. 设置环境变量（按你的实际路径改）
export ANDROID_HOME=$HOME/Android/Sdk
export KS=$PWD/keystore.jks
export KS_PASS='你的密码'
export KEY_ALIAS=halo

# 3. 构建
./build-pub.sh
```

产物：`HaloControlPub.apk`。

可选环境变量：`BT_DIR`（build-tools 目录）、`ANDROID_JAR`、`D8_JAR`、`KEY_PASS`。

### 构建执行器

APK 里的 `app/assets/halo_hook_pub` 不是闭源二进制，它由 `src/halo_hook_pub.c` 编译得到。需要 aarch64 工具链（或在 x86 上用交叉编译器/NDK）：

```bash
./build-hook.sh
# 等价于：gcc -static -O2 -o app/assets/halo_hook_pub src/halo_hook_pub.c -lpthread
# 交叉编译示例：CC=aarch64-linux-gnu-gcc ./build-hook.sh
```

`build-hook.sh` 会在替换资产前检查编译结果是不是 AArch64 ELF；在 x86 上误用默认 `gcc` 会直接报错，现有资产不会被覆盖。

`src/halo_hook17.c` 是同源的自用版（只有三处路径常量不同），需要时用同样参数编译。

发布 APK 的签名证书 SHA-256：`8D:BF:D7:28:6E:77:2C:52:1B:3D:BF:39:77:DE:81:90:F1:3A:D8:EF:F7:39:1B:21:0B:13:FB:DB:4D:5A:CB:74`（keystore alias `wheel`）。

`--target-sdk-version 27` 是历史兼容选择：本项目是旁加载、不做 Play 上架，先把已验证的旧行为留住；升级到更高 targetSdk 需要重新验证存储/权限行为。

## 更新记录

### v21.11（versionCode 216）— 2026-12-18

- 执行器：`filter=block` 现在只在光环开启时全拦；关闭光环（包括多段里的“关闭”阶段）强制放行官方 SET/EFF，避免关灯后官方灯效被锁死。
- 执行器：ptrace 不再只看顶层 `mode`，而是看当前有效 mode（含多段），修掉“关闭”阶段仍拦官方 STOP 的问题。
- 执行器：增加 `/data/local/tmp/monster_halo.lock` 单实例锁；App 启动前也会检查 `halo_hook17`，避免两个执行器同时抢灯。
- 执行器：效果指纹没变时也会读 `effect` 节点，掉电后能重新上电（仍只读 `effect`，不碰 `reg`）。
- App：调色盘保留当前明度；修正色轮光标位置；顶部光环开关的动画恢复正常。
- App：旧执行器状态改为「旧执行器 · 未验证」，不再把没有 `attached` 字段的状态误报成“已连接”。
- App：一键启动同时核对状态文件里的 `pid`，避免被旧状态文件骗成 `DEPLOY_OK`。
- 构建：`build-hook.sh` 编译后校验 ELF 架构，避免在 x86 开发机上误换执行器资产。
- 文档：修正 filter 切换的 `kill -9` 示例、预览算法表、状态说明和签名方案说明。

### v21.10（versionCode 215）— 2026-12-17

- 删除旧的 Binder 死代码和测试 Receiver（HaloController / HaloOfficial / Effect / HaloTestReceiver / PreviewView）；APK 不再带这些旧类。
- 预览动画改成与硬件模板一致：模式 1–4 用同一种渐变（只改周期），5/6 用同一种流光；README 说明预览不是硬件回读。
- 文档清理：`build.sh` 改为 `build-pub.sh`，删掉 LIGHTS 权限的旧描述，更新类结构。
- targetSdk 保持 27，并在 README 写清原因；升级更高 targetSdk 需重新验证。

### v21.9（versionCode 214）— 2026-12-17

- 启动前检查：非 iQOO 13（V2408A）直接拒绝；Android 17 放行（系统号不同也放行）；其它 Android 版本弹提示，确认后可继续。
- 执行器 C 侧也读取 `ro.product.model` 做机型检查；状态文件补上 `apply_ok` / `errno` / `pid` / `fw` / `last_ok`。
- App 在“接管了但下发失败”时显示「已连接 · 未生效」，不再只显示绿色已连接。
- 一键启动不再覆盖已有的 `filter` 文件。
- 高级参数里新增「停止执行器（归还系统控制）」；README 补卸载前清理步骤。
- 移除未使用的 CAMERA、LIGHTS 权限；README 补充 ptrace 只跟踪主线程的限制与签名证书指纹。

### v21.8（versionCode 213）— 2026-12-17

- 删除无调用方的 `RootHalo` 类和仓库里没有源码的 `app/assets/halo_push` 预编译二进制，APK 不再携带闭源 blob。
- README 在「安全边界」里补上执行器会给灯上电、会写 `effect = 1` 这一项。
- 新增 `build-hook.sh` 和构建执行器的说明。

### v21.7（versionCode 212）— 2026-12-17

- 执行器退出前先等待后台线程结束，再关闭灯光设备句柄（消除一个退出瞬间的低频竞态）。
- 配置读取上限从 16KB 提高到 64KB。
- 一键启动：路径做单引号转义，执行器 PID 只取第一个。
- 拖动亮度时不再无意义地重建四个色环开关。

### v21.6（versionCode 211）— 2026-12-17

- 关掉光环后不会被试听自动重新点亮；试听切到后台会停止。
- 拖完亮度/速度后马上退出，最后一次修改也会保存。
- 效果网格手动选效果 / 试听会自动暂停多段；多段卡片新增「多段 · 开/关」总开关。
- 「已连接 / 已启动」会确认真的接管了灯光服务，不再只看进程在不在。
- 多段列表删空再加回来从第一段重新计时；多段存在时的切段、暂停、恢复更稳定。
- 执行器通电失败会自动重试；ptrace 配置失败会报错并重连；查找灯光服务时不再误伤别的进程。
- 纯白颜色（-1）不再被当成“未设置”。
- 注：关掉光环后，系统/其它 App 触发的官方灯效照常工作。

### v21.5（versionCode 210）— 2026-12-17

- 对外版 App 恢复「亮度」滑块（执行器早已支持，之前只是界面没给控件）。拖动即可立即改变后盖灯亮度。

### v21.4（versionCode 209）— 2026-12-17

- 修正：顶部「光环」开关关闭（mode=11）时一律全灭，不管有没有配置多段；多段计时暂停，重新打开后从当前段重新计时。
- v21.3 按审计建议改成了「基础关闭但多段仍会亮」，这是错的，已按用户要求改回“关闭优先”。

### v21.3（versionCode 208）— 2026-12-17

代码审计后的可靠性修复：

- 执行器：ptrace 的所有异常出口都会尝试 DETACH，避免 `vlight-service` 被停在 syscall-stop。
- 执行器：效果指纹补全 `amp`、`b0`–`b3`、`u18`，只调亮度/幅度也会重新下发。
- 执行器：ioctl 失败时不再提交指纹，改为每 2 秒自动重试。
- 执行器：`stage_loop` 关闭时播放一轮后停在最后一段（原来直接不推进）。
- 执行器：电源判断改用最终生效的 stage mode（该行为在 v21.4 已按用户要求改回“关闭优先”）。
- 执行器：检查 `regs_write` 返回值、初始化 `b2`、状态文件写真实 `stages` 数量。
- App：测试广播 Receiver 改为不导出；一键启动会验证执行器 PID；修正 RootHalo 的超时判断顺序。
- 构建：修复 `KEY_ALIAS` 参数位置导致 `apksigner` 报错的问题。
- 仓库：清理历史构建脚本中出现过的旧签名口令（已重写 git 历史）。签名密钥本身从未上传。

### v21.2（versionCode 207）

- 对外版首个公开发布版本。

## 安全边界

执行器**只**做这些：
- 读 `SharedPreferences`
- 启动时用 `getprop` 读取 `ro.product.model` / `ro.build.display.id`（机型检查与状态诊断）
- `open("/dev/vlight")` + `ioctl(0xC1387612, 312字节)`
- `ptrace` 挂 `vlight-service`，拦停它的 ioctl
- 读 `/sys/class/leds/aw22xxx_led/effect`；读到 `0x00`（没通电）时写一次 `1` 给灯上电
- 写一个状态文件
- 用 `/data/local/tmp/monster_halo.lock` 做单实例锁（进程退出由内核释放，锁文件保留）

**不碰**：分区、`/dev/block`、`0x05/0x0E` 寄存器、`/sys/class/leds/aw22xxx_led/reg`、系统设置、灯的 HAL 服务。

## 卸载前

执行器是 root 放在 `/data/adb/monster_halo_pub` 的独立进程，卸载 App 不会自动清理它。

先在 App 的「高级参数」里点「停止执行器（归还系统控制）」（或先把光环关掉），再卸载；如果要把部署文件也清掉，在 root shell 中执行：

```bash
for p in $(pidof halo_hook_pub); do kill $p; done
rm -f /data/adb/monster_halo_pub/halo_hook_pub /data/adb/monster_halo_pub/filter /data/adb/monster_halo_pub/hook17.log /data/local/tmp/monster_halo.lock
rmdir /data/adb/monster_halo_pub 2>/dev/null
```

## 免责

仅供 iQOO 13（V2408A）+ 上述系统版本使用。需要 root，需自行承担风险。作者不提供一对一支持。

## 许可证

MIT License — 见 [LICENSE](LICENSE)。

随便改、随便传，保留版权声明就行。

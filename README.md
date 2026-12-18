玩机小白，有漏洞勿喷 😢

# Monster Halo

iQOO 13（V2408A）后盖 Monster Halo 光环控制工具。Android 应用负责界面、参数和状态显示；root 执行器负责灯光下发和 HAL 停止拦截。

当前版本：v21.17（versionCode 222）。v21.17 起应用包名改为 `com.monsterhalo.pub`，旧版不能直接覆盖升级，需要安装新包；旧版里的模块和配置不会自动带过去。

## 验证环境

| 项 | 值 |
|---|---|
| 机型 | iQOO 13（V2408A） |
| 系统 | OriginOS 17.0 / Android 17 |
| 版本号 | `PD2408D_A_17.2.13.3.W10` |
| root | KernelSU 临时内核 root |
| 执行器 | `halo_hook_pub`（package `com.monsterhalo.pub`） |

## 组成

- `app/`：Android 应用源码，包名 `com.monsterhalo.pub`，minSdk 26，targetSdk 37。
- `app/assets/halo_hook_pub`：AArch64 静态执行器，由 `src/halo_hook_pub.c` 编译。
- `src/halo_hook_pub.c`：对外版执行器源码。
- `src/halo_hook17.c`：自用版执行器源码，与对外版有三处路径常量不同。
- `docs/`：技术原理解析，包含 312 字节结构、ioctl、ptrace 和 prefs 说明。

运行方式：

```
Android App（普通 UID）
  ├─ 写 SharedPreferences
  └─ 通过 su 部署并启动执行器

halo_hook_pub（root）
  ├─ 轮询 SharedPreferences
  ├─ ioctl(/dev/vlight, 312 字节)
  ├─ ptrace vlight-service，修改其 ioctl 参数
  └─ 写状态文件
```

执行器只跟踪 `vlight-service` 的主线程。本机该服务只有主线程。若系统改为从其它线程下发 STOP，需要扩展跟踪范围。

`HaloPreview` 为界面示意，不读取硬件状态。模式 1–4 对应 type 3 渐变（周期不同），模式 5/6 对应 type 5 流光。

## 现有预设效果实际使用的 type

App 原有的 8 个预设效果和底层的 type 映射保持不变；它们现在是效果区里的普通模块，也可以移动位置或删除。执行器真正写入 312 字节包 `type` 字段的编号如下：

| App mode | 效果 | 实际 type |
|---|---|---|
| 0 | 常亮 | 0 |
| 1 | 呼吸 | 3 |
| 2 | 心跳 | 3 |
| 3 | 脉冲 | 3 |
| 4 | 闪烁 | 3 |
| 5 | 流光 | 5 |
| 6 | 跑马 | 5 |
| 11 | 关闭 | 0（全零包）并发送 `CMD_STOP` |

模式 1–4 的差别是时间参数与固定周期，硬件 type 都是 3。模式 2/3/4 的周期分别固定为 1.2/0.9/0.5 秒。

## 官方 WorkMode 0–10

下面这些编号来自设备 vendor HAL 的 `vendor.vivo.hardware.vlight.WorkMode` 枚举：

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

这些编号是从官方 HAL 枚举里扒出来的；只确认存在这些模式，没有逐一做严谨对比测试，实际视觉表现以设备为准。枚举常量名只是官方内部命名，不代表 App 现有视觉名称，例如现有“常亮”预设固定使用 type 0，而官方枚举里 0 叫 `FLASH`。

App 在“效果”卡片的模块下面放了一个“+”方框。点开后先进入官方 Type 0–10 的选择列表；界面写明：这些 type 从官方接口扒出、开发者没有逐一试过、可以自行探索，以及“由于驱动问题，不同的 type 接口可能表现出一样的效果”。

在列表里点一个 Type 会进入模块编辑：可以改模块名称、拖四灯滑块调时序，也可以完全不动参数；最后必须点一次「保存」，模块才会生成并出现在效果区（如果该 Type 已有模块则更新它）。时序默认是 0.25/0.50/0.75/1.00 秒；四灯不同会前后错开，看起来像流动或拖尾，四灯相同会一起变。每条滑块实际写入该灯 `t1`–`t4` 为同一个值、`u18=0`，范围 0.05–10.00 秒。名称默认是 `Type N`，留空也回到默认名。

效果区里的所有模块（包括原有 8 个预设）都可以长按：上移、下移、移到最前、移到最后或删除。选择列表底部有「恢复默认模块」，会补回并重置为 8 个预设在前、自定义模块在后，自定义模块会保留。

选中模块后，执行器使用对应 type 和四灯时序值，总时长固定为实验值 `0x7FFFFFFF`、`repeat=-1`；此时速度滑杆和全局 `u18` 不参与实际下发。颜色、亮度仍按当前选择。自定义模块覆盖期间多段不生效；选择原有效果或启用多段会退出覆盖。`HaloPreview` 仍按基础效果示意，不代表实际动画。

## 兼容性

- iQOO 13（V2408A）的 Android 15（`PD2408_A_15.0.26.0.W10.V000L1`）：灯驱动使用 `aw2027` 分支，`ioctl(0xC1387612)` 返回 `EPERM`，实测不可用。
- 其它机型与系统版本未验证。

## 机型与系统检查

- App 读取 `Build.MODEL`。不包含 `V2408A` 时拒绝启动。
- 执行器读取 `ro.product.model`。不包含 `V2408A` 时退出。
- Android 17 放行。其它 Android 版本显示提示，确认后仍可继续尝试。

## 使用

1. 安装仓库中的 `HaloControlPub.apk`。
2. 打开 App，点击「一键启动」，在 root 管理器中授权。
3. 选择效果、颜色和亮度。点效果区下面的“+”，选一个官方 Type，进模块编辑改名称/时序（也可以不改），点「保存」生成模块；长按效果区里的模块可以移动或删除。

补充说明：

- 临时 root 在重启后失效。重启后需要重新授权并再点击一次「一键启动」。
- 更换执行器版本或一键启动失败时，使用顶部「重装 / 重启执行器」。
- 一键启动部署到 `/data/adb/monster_halo_pub/`，并在 `/data/local/tmp/monster_halo.lock` 申请单实例锁。
- 一键启动不覆盖已有的 `/data/adb/monster_halo_pub/filter`。文件不存在时写入 `pass-system`。
- `filter=block` 只在光环开启时拦截官方 SET/EFF。关闭光环（包括多段中的关闭阶段）时，官方 SET/EFF/STOP 全部放行，官方氛围光效能正常关闭。
- `halo_hook17` 与 `halo_hook_pub` 不能同时运行。对外版一键启动前会检查 `halo_hook17`。
- 状态文件为 `/storage/emulated/0/Android/data/com.monsterhalo.pub/files/halo_status.json`。旧执行器缺少 `attached` 字段时，App 显示「旧执行器 · 未验证」。
- 模块的顺序和删除只影响主效果网格；多段编排和「试听全部效果」仍按原有 8 个预设工作。
- 每个官方 Type 目前只对应一个自定义模块；再次保存是更新。
- 自定义时序统一为每灯一个秒数，写入 `t1=t2=t3=t4`、`u18=0`，没有逐阶段的 `u18` 调节。

## 构建

需要 JDK（`javac` / `java`）、Android SDK（platform 37、build-tools 35，d8 使用 35）、`zip` 和 keystore。仓库不包含签名密钥。

```bash
keytool -genkey -v -keystore keystore.jks -alias halo \
  -keyalg RSA -keysize 2048 -validity 10000

export ANDROID_HOME=$HOME/Android/Sdk
export KS=$PWD/keystore.jks
export KS_PASS='你的密码'
export KEY_ALIAS=halo

./build-pub.sh
```

产物：`HaloControlPub.apk`。

可选环境变量：`BT_DIR`、`ANDROID_JAR`、`D8_JAR`、`KEY_PASS`。

### 构建执行器

`app/assets/halo_hook_pub` 由 `src/halo_hook_pub.c` 编译：

```bash
./build-hook.sh
# 交叉编译：CC=aarch64-linux-gnu-gcc ./build-hook.sh
```

`build-hook.sh` 编译后检查 ELF 架构。结果不是 AArch64 时退出，不替换现有资产。

`src/halo_hook17.c` 与 `src/halo_hook_pub.c` 有三处路径常量不同，使用相同编译参数。

APK 使用新的签名证书，SHA-256：`DE:B3:09:4B:79:77:8A:51:24:31:89:C7:9C:D2:13:18:7B:9E:3E:7E:AE:15:74:11:46:87:78:02:03:3E:B0:5F`（keystore alias `halo`）。v21.17 更换了包名和签名证书，旧版 APK 无法覆盖升级。

`--target-sdk-version 37`。App 只申请 `VIBRATE`，状态文件写在 App 自己的外部私有目录，不需要存储权限；Android 15+ 的强制 edge-to-edge 已通过 `WindowInsets` 给状态栏/导航栏留出间距。

## 目录

| 路径 | 说明 |
|---|---|
| `app/` | 对外版 Android 源码 |
| `app/assets/` | 后盖图、四段光环遮罩、预编译执行器 |
| `src/halo_hook_pub.c` | 对外版执行器源码 |
| `src/halo_hook17.c` | 自用版执行器源码 |
| `build-pub.sh` | 构建 APK |
| `build-hook.sh` | 构建执行器（需要 aarch64 工具链） |
| `docs/` | 技术文档 |

## 执行器访问范围

访问项：

- `SharedPreferences`（`/data/user/0/com.monsterhalo.pub/shared_prefs/halo.xml`）
- `ro.product.model`、`ro.build.display.id`（通过 `getprop`）
- `/dev/vlight`：`ioctl(0xC1387612, 312 字节)` 下发效果；`ioctl(0x760F)` 停止
- `vlight-service`：ptrace attach，匹配并修改需要拦截的 ioctl 参数。光环开启时修改 STOP；`filter=block` 且光环开启时也修改 SET/EFF；关闭光环后完全放行
- `/sys/class/leds/aw22xxx_led/effect`：读取状态，值为 `0x00` 时写入 `1`
- `/data/adb/monster_halo_pub/filter`：只读
- 状态文件 `/storage/emulated/0/Android/data/com.monsterhalo.pub/files/halo_status.json`
- 单实例锁 `/data/local/tmp/monster_halo.lock`

不访问：

- `/dev/block/*`
- 任何分区或 `/system`
- `/sys/class/leds/aw22xxx_led/reg`
- 寄存器 `0x05`、`0x0E`
- 系统设置
- 不终止、不重启 `vlight-service`

## 卸载

执行器是 `/data/adb/monster_halo_pub` 下的独立 root 进程。卸载 App 不会停止或删除执行器。

先在 App 的「高级参数」中点击「停止执行器（归还系统控制）」，或先关闭光环，再卸载。需要清理部署文件时，在 root shell 中执行：

```bash
for p in $(pidof halo_hook_pub); do kill $p; done
rm -f /data/adb/monster_halo_pub/halo_hook_pub /data/adb/monster_halo_pub/filter /data/adb/monster_halo_pub/hook17.log /data/local/tmp/monster_halo.lock
rmdir /data/adb/monster_halo_pub 2>/dev/null
```

## 适用范围

本工具仅在 iQOO 13（V2408A）与 Android 17 / `PD2408D_A_17.2.13.3.W10` 上验证。其它机型、系统版本和修改后的系统未验证。

使用前请确认设备型号和系统版本与上表一致。运行需要 root 权限；临时 root 在重启后失效。

## 许可证

MIT License，见 [LICENSE](LICENSE)。允许使用、修改和再分发；需要保留版权声明和许可声明。

## 版本记录

### v21.17（versionCode 222）- 2026-12-18

- 包名改为 `com.monsterhalo.pub`，并更换新的签名证书。这是新的应用包，不能直接覆盖旧版；旧版里的模块和配置不会自动带过去。
- 执行器内置的 SharedPreferences 和状态文件路径同步切换。
- 功能不变：官方 Type 0–10、模块、滑块、多段和原有 8 个预设都保持原样。

### v21.16（versionCode 221）- 2026-12-18

- 执行器：关闭光环（`mode=11`，含多段关闭阶段）时不再拦截官方 STOP，修复官方氛围光效打开后关不掉的问题。
- 执行器：光环开启时继续保护我们的效果，STOP 拦截逻辑不变；`filter=block` 行为不变。
- 文档：更新关闭光环时官方 SET/EFF/STOP 全部放行的说明。

### v21.15（versionCode 220）- 2026-12-18

- App：点“+”先选 Type，再进统一模块编辑；名称和四灯滑块可以不改，点一次「保存」即生成模块。
- App：保留「由于驱动问题，不同的 type 接口可能表现出一样的效果」的提示。
- App：效果区所有模块（包括 8 个预设）都可以长按上移、下移、移到最前/最后或删除；选择列表底部增加「恢复默认模块」。
- App：模块保存后自动选中并应用；每个 Type 仍对应一个模块。
- 文档：同步统一保存流程、驱动提示和模块移动/删除说明。

### v21.14（versionCode 219）- 2026-12-18

- App：时序编辑改成四灯各一条可拖动滑块，增加“时序是什么、调了会怎样”的简短说明。
- App：滑块范围 0.05–10.00 秒，每个灯实际写入 `t1=t2=t3=t4`、`u18=0`。
- App：保存时序后自动关闭开发界面、选中并应用新模块，修复保存后看不到模块的问题。
- 构建：targetSdk 从 27 升到 37，compileSdk 37；Android 15+ 的强制 edge-to-edge 已做系统栏 inset 适配。只申请 `VIBRATE`，其余使用 App 私有目录，不需要新增权限。
- 文档：同步滑块说明、自动生成/切换模块的流程和 targetSdk 37 说明。

### v21.13（versionCode 218）- 2026-12-18

- App：每个官方 type 增加四灯 `t1,t2,t3,t4,u18` 自定义时序编辑，默认填入测试时序。
- App：保存时序后自动在效果区生成一个同款自定义模块，名称使用自定义名称或默认 `Type N`；每个 type 只保留一个模块，可修改或移除。
- App：自定义模块和原有 8 个效果一起显示、选择，原有 8 个预设的效果映射不变。
- 执行器：选中有自定义时序的 type 时，按四灯时序下发；`totalTime=0x7FFFFFFF`、`repeat=-1`。未配置时序时保持原逻辑。
- App：移除「诊断信息」入口以及 Android 侧诊断拉取代码。
- 文档：同步说明自定义时序、自动模块和现有预设实际使用的 type。

### v21.12（versionCode 217）- 2026-12-18

- App：效果区 8 个模块下方新增“+”方框，点开后进入官方 Type 0–10 开发界面。
- App：开发界面写明这些 type 从官方接口扒出、开发者没有逐一试过、可自行探索。
- App：默认名称为 `Type 0`…`Type 10`，每个 type 都可以改名并保存。
- App：原有 8 个效果、颜色、亮度、多段和试听逻辑保持原样。
- 执行器：新增 `work_mode_on` / `work_mode` 覆盖，只替换 312 字节包里的 `type`。
- 执行器：效果指纹包含官方 type；状态文件增加最近一次实际下发的 `type`。
- 文档：列出原有预设实际使用的 type，并补充官方 WorkMode 枚举来源和未逐一对比测试的说明。

### v21.11（versionCode 216）- 2026-12-18

- 执行器：`filter=block` 仅在光环开启时拦截 SET/EFF；光环关闭或当前多段阶段为关闭时，官方 SET/EFF 放行。
- 执行器：ptrace 使用当前有效 mode（包含多段）判断停止保护。多段关闭阶段不再拦截官方 STOP。
- 执行器：增加 `/data/local/tmp/monster_halo.lock` 单实例锁。App 一键启动前检查 `halo_hook17`。
- 执行器：效果指纹未变化时仍读取 `effect` 节点。检测到 `0x00` 时重新上电并下发。
- App：调色盘保留当前明度；修正色轮光标位置；恢复顶部光环开关动画。
- App：状态文件缺少 `attached` 时显示「旧执行器 · 未验证」。
- App：一键启动校验状态文件中的 `pid`，避免旧状态文件返回 `DEPLOY_OK`。
- 构建：`build-hook.sh` 校验 ELF 架构。非 AArch64 编译结果不替换现有资产。
- 文档：修正 filter 切换示例（使用 SIGTERM）、预览算法表、状态字段和签名说明。

### v21.10（versionCode 215）- 2026-12-17

- 移除未使用的 Binder 类和测试 Receiver（HaloController / HaloOfficial / Effect / HaloTestReceiver / PreviewView）。
- 预览动画与执行器模板一致：模式 1–4 为 type 3 渐变，模式 5/6 为 type 5 流光。
- 文档：`build.sh` 改为 `build-pub.sh`，删除 LIGHTS 权限旧描述，更新类结构。
- targetSdk 保持 27。提高前需要重新验证存储和权限行为。

### v21.9（versionCode 214）- 2026-12-17

- 启动检查：Build.MODEL 不包含 V2408A 时拒绝；Android 17 允许，其它版本提示后继续。
- 执行器读取 `ro.product.model`；状态文件增加 `apply_ok` / `errno` / `pid` / `fw` / `last_ok`。
- App 在接管但下发失败时显示「已连接 · 未生效」。
- 一键启动保留已有的 `filter` 文件。
- 增加「停止执行器（归还系统控制）」；README 补充卸载清理步骤。
- 移除 CAMERA、LIGHTS 权限；README 补充主线程 ptrace 限制和签名证书指纹。

### v21.8（versionCode 213）- 2026-12-17

- 移除无调用方的 RootHalo 类和 `app/assets/halo_push` 预编译二进制。
- README 说明执行器写入 `effect=1` 的范围。
- 增加 `build-hook.sh` 及构建执行器说明。

### v21.7（versionCode 212）- 2026-12-17

- 执行器退出前等待 watcher 线程结束，再关闭 `/dev/vlight` 句柄。
- 配置读取上限从 16KB 提高到 64KB。
- 一键启动对路径做 shell 单引号转义；PID 取第一个。
- 调整亮度时不再重建四个色环控件。

### v21.6（versionCode 211）- 2026-12-17

- 关闭光环后停止试听；试听进入后台时停止。
- 亮度或速度修改后立即保存。
- 手动选择效果或开始试听后自动暂停多段；增加多段总开关。
- 状态检查确认执行器已 attach 灯光服务。
- 多段列表删除后重新添加，从第一段重新计时。
- 执行器：上电失败自动重试；ptrace 配置失败时重连；查找服务时按 cmdline argv[0] 匹配。
- 纯白颜色（-1）按有效颜色处理。
- 关闭光环时，系统官方灯效继续工作。

### v21.5（versionCode 210）- 2026-12-17

- 对外版 App 增加亮度滑块。

### v21.4（versionCode 209）- 2026-12-17

- 顶部「光环」关闭（mode=11）时，灯光全灭并暂停多段计时；重新打开后从当前段重新计时。
- 移除 v21.3 的「基础关闭但多段仍点亮」行为。

### v21.3（versionCode 208）- 2026-12-17

- 执行器：所有异常出口尝试 DETACH。
- 执行器：效果指纹包含 amp、b0–b3、u18。
- 执行器：ioctl 失败时不提交指纹，每 2 秒重试。
- 执行器：stage_loop=0 时播放一轮后停在最后一段。
- 执行器：检查 regs_write 返回值；初始化 b2；状态文件写入真实 stages 数量。
- App：测试广播 Receiver 改为不导出；一键启动校验执行器 PID；修正 RootHalo 超时判断顺序。
- 构建：修复 KEY_ALIAS 参数顺序。
- 仓库：重写历史以移除构建脚本中的旧签名口令；签名密钥未上传。

### v21.2（versionCode 207）

- 对外版首个发布版本。

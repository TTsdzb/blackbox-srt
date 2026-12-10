# BlackBox SRT

应急黑匣子实时推流与服务端断流不坏档取证方案：

- **Android 推流端**：基于 `StreamPack 3.2.1`（官方 C++ `libsrt` + `srtdroid`、`MediaCodec` 硬件表面编码、SRT 动态码率调节），配备自研零拷贝 OpenGL ES 时间戳/GPS 水印注入、推流全屏实时预览（所见即所推、启动自动跟随设备横竖屏、长按画面任意位置退出）、`LocationManager` 零 GMS 定位、断网指数退避 + `NetworkCallback` 瞬时重连、可选本地 MPEG-TS 同步兜底，以及基于 **LSPosed / libxposed API 102** 的纯内存系统保活与通知身份伪装。
- **Material You 自适应界面**：支持 Android 12+ 莫奈动态取色（低版本回退 Sage Botanical 明暗主题），自适应手机底部导航与平板宽屏双栏布局。
- **服务端接收与落盘**：`MediaMTX`（Docker Compose）监听 `8890/udp` SRT 推流，按 `fMP4` 格式每 `1s` 分片实时落盘，断电或手机损毁时已上传片段全部完整可播。

---

## 1. 服务端部署（MediaMTX + Docker Compose）

服务端配置位于 [`server/`](server/)：

```bash
cd server
# 1) 修改 mediamtx.yml 中的 srtPublishPassphrase / srtReadPassphrase（10–79 个字符，或留空关闭加密）
# 2) 用普通用户（UID/GID 1000）提前建好 recordings 目录，避免 Docker daemon 以 root 创建
mkdir -p recordings
docker compose up -d
docker compose logs -f
```

设计要点：
- **非 root 运行**：`user: "1000:1000"`，宿主机普通用户无需 `sudo` 即可读写和备份 `./recordings/`。
- **零 Docker 托管卷**：配置文件 `./mediamtx.yml` 与录像目录 `./recordings` 全部绑定在当前目录。
- **最小暴露面**：仅开放 `8890/udp`（SRT）；`8554/tcp`（RTSP 回看）默认绑定 `127.0.0.1`，仅限本机或 SSH 隧道访问。公网推流环境可在服务器/内网网关上搭配 `frp` 将 `8890/udp` 转发至内网 MediaMTX。

---

## 2. 编译与签名

1. 配置 `local.properties`（指定 `sdk.dir`）与 `signing.properties`（不要提交到 git）：
   ```bash
   cp signing.properties.example signing.properties
   # 填入 keystore 路径、密码与 alias
   ```
2. 执行单元测试、Release 构建与签名校验：
   ```bash
   ./gradlew testDebugUnitTest assembleRelease
   apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
   ```
   输出 APK 位于 `app/build/outputs/apk/release/app-release.apk`。

---

## 3. 后台保活、通知伪装与 LSPosed API 102 激活指引

### 方案 A：LSPosed API 102 静态作用域保活 + 通知身份伪装（默认开启，无需 `su`）

模块已按 **libxposed API 102** 规范打包（`META-INF/xposed/module.prop` 配置 `staticScope=true`，`scope.list` 默认声明 **`system`** 与 **`com.android.systemui`**，支持 `autoHotReload=true` 与 `XposedService` 双向状态通信）：

1. 在 LSPosed 管理器中启用 **BlackBox SRT** 模块（静态作用域会自动勾选 `系统框架 (android)` 与 `系统界面 (com.android.systemui)`）；
2. 重启设备后打开 App，进入「守护」页确认 LSPosed 状态已激活，并点击 **“忽略电池优化”** 完成系统电池白名单授权；
3. 如需调整伪装样式，可在「守护」页切换系统伪装预设（如 Google Play 服务 / 系统界面 / 系统设置）并点击预览卡片自定义通知标题与正文。

**纯内存 Hook 说明（不写入任何系统数据库或磁盘文件，关闭模块即完全还原）**：
- `AospAndroid15FgsHookPlugin`：在 `ActiveServices` 中仅对本应用放行 Android 14/15 后台 FGS（`camera|microphone|location`）启动检查。
- `AospKeepAliveHookPlugin`：在 `DeviceIdleController`（Doze 白名单）、`AppStandbyController`（Active 待机桶）与 `ProcessStateRecord.setCurAdj`（仅推流期间将本应用 OOM `adj` 上限钳制在 `-700`，停流即释放）实现纯内存保活。
- `ColorOs15GuardHookPlugin` / `MiuiHyperOsGuardHookPlugin`：分别适配 ColorOS 15 与 MIUI / HyperOS（`Greeze`、`SmartPower`、`ProcessManager`、`AutoStart`），仅对本应用豁免后台冻结与查杀。
- `AospNotificationDisguiseHookPlugin` + `SystemUiNotificationDisguiseHook`：在 `system_server` 与 `SystemUI` 中将本应用的常驻前台通知来源身份与图标伪装成所选系统包名（如 `com.google.android.gms`）。

### 方案 B：可选 Root (`su`) 兜底（默认关闭，可随时一键还原）

如果设备未安装 LSPosed，可在 **「守护」→「高级保活、Root 执行与编码器诊断」** 中开启或手动执行 `su` 保活。所有命令均严格限定在本应用包名与当前 PID，支持随时点击 **“恢复默认”** 还原：

| 命令 | 作用范围 | 持久性与还原方式 |
| :--- | :--- | :--- |
| `echo -900 > /proc/<pid>/oom_score_adj` | 仅当前进程 PID | 纯内存状态，进程退出即自动消失 |
| `dumpsys deviceidle whitelist +<pkg>` / `cmd deviceidle whitelist +<pkg>` | 仅本应用 Doze 白名单 | 写入系统 whitelist，`revert()` 执行 `-<pkg>` 移出 |
| `am set-standby-bucket <pkg> active` | 仅本应用待机桶 | `revert()` 执行 `working_set` 还原 |
| `cmd appops set <pkg> RUN_IN_BACKGROUND / RUN_ANY_IN_BACKGROUND ... allow` | 仅本应用 AppOps | `revert()` 执行 `cmd appops reset <pkg>` 还原（MIUI/HyperOS 同步保护 `op 10008` 自启动） |

---

## 4. 全屏实时预览、隐蔽后台与快捷控制

- **全屏实时预览**：推流中点击主操作区的 **「预览」** 按钮即可全屏查看与 SRT 编码端同源的实时画面（含左上角实时时间/GPS 水印与顶部 REC 状态胶囊）；启动推流时自动依据设备当前显示旋转方向决定横竖屏输出（`1280×720` 或 `720×1280` 等）。在预览界面中，**单击**切换提示浮层显隐，**长按画面任意位置**立即退出预览（返回键或锁屏熄屏也会自动退出并释放预览表面，后台持续推流不中断）。
- **隐身后台**：主界面 `MainActivity` 已配置 `excludeFromRecents="true"` 与 `autoRemoveFromRecents="true"`，点击「隐身」或「隐身后台」后会立即从最近任务视图中消失，仅保留伪装通知（点击通知可重新呼出控制界面）。
- **快捷开关**：支持添加到系统下拉控制中心（Quick Settings Tile：`Sync Guard`），锁屏下拉即可一键启停。

---

## 5. 已适配机型与扩展开发指南（欢迎 Fork 适配）

内置设备画像会根据品牌、机型与 ROM 自动匹配（未命中时回退 `GenericDeviceProfile`）：
- **OnePlus Ace 3（`PJE110` / ColorOS 15）**：`OnePlusAce3ColorOs15Profile` —— 支持 `0.6x` 超广角一键切换、`ColorOsRootKeepAliveAdapter`、禁用 CPU AV1。
- **Xiaomi Pad 6 Pro（`23046RP50C` / MIUI·HyperOS）**：`XiaomiPad6ProProfile` —— 自动隐藏不兼容的 `0.6x` 超广角、`MiuiRootKeepAliveAdapter`、横屏启动自动输出横向画面、禁用 CPU AV1。

新增机型或 ROM 适配请参考项目级 Runbook [`.agents/skills/add-device-profile/SKILL.md`](.agents/skills/add-device-profile/SKILL.md)，核心扩展接口如下：

| 扩展点 | 接口 / 基类 | 注册入口 |
| :--- | :--- | :--- |
| **机型/摄像头/编码器画像** | `io.blackbox.srt.device.DeviceProfile` | `DeviceProfileRegistry.register(...)`（`DeviceProfileRegistry.kt`） |
| **Root 后台保活命令** | `io.blackbox.srt.device.RootKeepAliveAdapter`（可继承 `GenericRootKeepAliveAdapter`） | 由对应 `DeviceProfile.rootKeepAliveAdapter()` 返回 |
| **LSPosed API 102 系统 Hook** | `io.blackbox.srt.xposed.RomHookPlugin` | 添加到 `BlackBoxXposedModule.plugins` 列表 |
| **视频水印信息行** | `io.blackbox.srt.overlay.OverlayDataProvider` | 传给 `WatermarkBitmapRenderer.setProviders(...)` |

# BlackBox SRT

应急黑匣子实时推流与服务端断流不坏档取证方案：

- **Android 推流端**：基于 `StreamPack 3.2.1`（官方 C++ `libsrt` + `srtdroid`、`MediaCodec` 硬件表面编码、SRT 动态码率调节），自研零拷贝 OpenGL ES 时间戳/GPS 水印注入、`LocationManager` 零 GMS 定位、断网指数退避 + `NetworkCallback` 瞬时重连、可选本地 MPEG-TS 同步兜底，以及基于 **LSPosed / libxposed API 102** 的零 `su` 纯内存系统保活体系。
- **服务端接收与落盘**：`MediaMTX`（Docker Compose）监听 `8890/udp` SRT 推流，按 `fMP4` 格式每 `1s` 分片实时落盘，断电或手机瞬间损毁时已上传片段全部完整可播。

---

## 1. 服务端部署（MediaMTX + Docker Compose）

服务端配置位于 [`server/`](server/)：

```bash
cd server
# 1) 修改 mediamtx.yml 中的 srtPublishPassphrase / srtReadPassphrase（10–79 个字符）
# 2) 用普通用户（UID/GID 1000）提前建好 recordings 目录，避免 Docker daemon 以 root 创建
mkdir -p recordings
docker compose up -d
docker compose logs -f
```

设计要点：
- **非 root 运行**：`user: "1000:1000"`，宿主机普通用户无需 `sudo` 即可读写和备份 `./recordings/`。
- **零 Docker 托管卷**：配置文件 `./mediamtx.yml` 与录像目录 `./recordings` 全部绑定在当前目录。
- **最小暴露面**：仅开放 `8890/udp`（SRT）；`8554/tcp`（RTSP 回看）默认绑定 `127.0.0.1`，仅限本机或 SSH 隧道访问。

---

## 2. 编译与签名

1. 配置 `local.properties`（指定 `sdk.dir`）与 `signing.properties`（不要提交到 git）：
   ```bash
   cp signing.properties.example signing.properties
   # 填入你的 keystore 路径、密码与 alias
   ```
2. 执行测试与 Release 构建：
   ```bash
   ./gradlew testDebugUnitTest
   ./gradlew assembleRelease
   ```
   输出 APK 位于 `app/build/outputs/apk/release/app-release.apk`。

---

## 3. 后台保活与 LSPosed API 102 激活指引

### 方案 A：LSPosed API 102 纯内存保活 + 系统电池不受限（默认开启，无需 `su`）

模块已按 **libxposed API 102** 规范打包（`META-INF/xposed/module.prop`、`java_init.list`、`scope.list`，支持 `autoHotReload=true` 与 `XposedService` 双向状态通信）：

1. 在 LSPosed 管理器中启用 **BlackBox SRT** 模块；
2. 作用域勾选 **`系统框架` (`system`)**（App 端也可通过界面内的“向 LSPosed 请求 system 系统框架作用域”按钮直接触发）；
3. 重启手机后打开 App，顶部状态标签显示 `LSPosed API 102 (system ✓)` 即生效；
4. 点击界面上的 **“申请系统电池不受限（零 Root）”** 按钮完成系统电池白名单授权。

**纯内存 Hook 说明（不写入任何系统数据库或磁盘文件，关闭模块即完全还原）**：
- `AospAndroid15FgsHookPlugin`：在 `ActiveServices` 中仅对本应用放行 Android 14/15 后台 FGS（`camera|microphone|location`）启动检查。
- `AospKeepAliveHookPlugin`：在 `DeviceIdleController`（Doze 白名单）、`AppStandbyController`（Active 待机桶）与 `ProcessStateRecord.setCurAdj`（仅推流期间将本应用 OOM `adj` 上限钳制在 `-700`，停流即释放）实现纯内存保活。
- `ColorOs15GuardHookPlugin`：仅对本应用拦截 OPlus/ColorOS 后台冻结与 FGS 拦截。

### 方案 B：可选 Root (`su`) 兜底（默认关闭，可随时一键还原）

如果设备未安装 LSPosed，可在设置第 4 节开启 **“推流启动时应用 Root (su) 兜底”**。所有命令均严格限定在本应用包名与当前 PID，支持界面内 **“一键还原 Root 修改”**：

| 命令 | 作用范围 | 持久性与还原方式 |
| :--- | :--- | :--- |
| `echo -900 > /proc/<pid>/oom_score_adj` | 仅当前进程 PID | 纯内存状态，进程退出即自动消失 |
| `dumpsys deviceidle whitelist +<pkg>` / `cmd deviceidle whitelist +<pkg>` | 仅本应用 Doze 白名单 | 写入系统 whitelist，`revert()` 执行 `-$pkg` 移出 |
| `am set-standby-bucket <pkg> active` | 仅本应用待机桶 | `revert()` 执行 `working_set` 还原 |
| `cmd appops set <pkg> RUN_IN_BACKGROUND / RUN_ANY_IN_BACKGROUND / AUTO_START allow` | 仅本应用 AppOps | `revert()` 执行 `cmd appops reset <pkg>` 还原 |

---

## 4. 隐蔽后台与快捷控制

- 主界面 `MainActivity` 已配置 `excludeFromRecents="true"` 与 `autoRemoveFromRecents="true"`，点击“隐藏界面后台运行”后会立即从多任务视图消失，仅保留可自定义文案的常驻伪装通知（点击通知可重新呼出控制界面）。
- 支持添加到系统下拉快捷开关（Quick Settings Tile：`Sync Guard`），锁屏下拉即可一键启停。

---

## 5. 设备与 ROM 扩展开发指南（欢迎 Fork 适配）

| 扩展点 | 接口 / 基类 | 注册入口 |
| :--- | :--- | :--- |
| **机型/摄像头/编码器画像** | `io.blackbox.srt.device.DeviceProfile` | `DeviceProfileRegistry.register(...)`（可在 `BlackBoxApp.onCreate()` 调用） |
| **Root 后台保活命令** | `io.blackbox.srt.device.RootKeepAliveAdapter`（可继承 `GenericRootKeepAliveAdapter`） | 由对应 `DeviceProfile.rootKeepAliveAdapter()` 返回 |
| **LSPosed API 102 系统 Hook** | `io.blackbox.srt.xposed.RomHookPlugin` | 添加到 `BlackBoxXposedModule.plugins` 列表 |
| **视频水印信息行** | `io.blackbox.srt.overlay.OverlayDataProvider` | 传给 `WatermarkBitmapRenderer.setProviders(...)` |

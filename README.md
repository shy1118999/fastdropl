# 面对面快传

「面对面快传」是一款原生 Android 应用，用于两台手机之间的一次性面对面文件传输。无需广告、登录或云端中转，也无需两台设备处于同一局域网，更不必手动打开系统热点或输入 Wi-Fi 密码。

仓库：[`https://github.com/shy1118999/fastdropl`](https://github.com/shy1118999/fastdropl)  
应用包名：`xin.shaohang.fastdrop`  
最低系统：Android 8.0（API 26）  
目标系统：Android 15（API 35）

## 核心功能

- 首页保留「发送文件」「接收文件」「打开保存的文件夹」和「传输记录」
- **LocalSend 风格显示名**：首次启动随机生成中文昵称（如「欢快的狐狸-42」），可在首页编辑；附近列表、会话页与传输记录会展示该名称，并随局域网 / 蓝牙发现广播
- **品牌图标**：双手机 + 琥珀传输束的自适应图标（含 monochrome），首页展示同一标识
- 支持照片、视频、APK 以及任意文件，按原文件直传，不做压缩
- 权限说明为中文；拒绝后可再次申请或跳转系统应用设置
- 发送方自动创建直连通道（优先同一局域网，否则临时 Wi-Fi），并在屏幕上显示二维码作为备用
- 接收方优先点选附近设备；也可扫码
- 本地 TCP 流式传输，实时显示进度与速度（MB/s），支持取消
- 每个文件传输完成后进行 SHA-256 校验
- 接收文件保存到 `下载/面对面快传/`，文件名自动消毒并处理重名；首页 / 接收完成页 / 传输记录可打开该文件夹（系统文件管理器打不开时会提示路径）
- 传输过程运行在前台服务中（`connectedDevice|dataSync`），屏幕变暗后仍可继续
- 传输记录保存在本机，可点按打开已发送或已接收的文件
- 传输结束或取消后，自动关闭服务、释放热点与网络回调，并恢复手机原来的网络

## 连接与发现架构

1. **同一局域网优先**  
   若发送方已连上 Wi-Fi 并拿到局域网 IPv4，则直接在本机监听 TCP，通过 NSD/mDNS（`_fastdrop._tcp`）广播显示名与连接载荷，并生成「局域网」二维码。接收方点选附近设备或扫码后，**不会**再去连临时热点，而是直接 TCP 连接。

2. **不在同一网络时用临时 Wi-Fi**  
   若发送方没有可用局域网，或用户点了「改用临时 Wi-Fi」：优先 `WifiManager.startLocalOnlyHotspot()`；失败则回退 `WifiP2pManager.createGroup()`。二维码 / BLE 载荷携带 SSID/密码/IP/端口/令牌。接收方用 `WifiNetworkSpecifier`（Android 10+）加入后再 TCP 传输。

3. **附近设备自动发现**  
   - **局域网 NSD**：同一 Wi-Fi 下自动发现，点选即可连接（等价于扫码）。  
   - **蓝牙 LE**：双方打开蓝牙后，发送方在等待页广播会话；接收方扫描并点选后，经 GATT 读取完整连接载荷，再自动走局域网 TCP 或临时 Wi-Fi，**无需扫码**。  
   - **跨网络自动回退**：发送方若已有局域网 IP，会先按局域网广播。接收方先尝试局域网 TCP；失败则通过蓝牙请求发送方改走临时 Wi-Fi。发送方若约 12 秒内无人连上，也会自动改用临时通道并更新二维码。不必先猜「改用临时 Wi-Fi」。  
   - **Wi-Fi Direct**：仅作为发送方创建临时通道的系统回退，不再把无法交换会话信息的 P2P 设备列进可点列表。  
   - **二维码**：始终保留为备用路径。扫到旧的局域网码时，需等发送页二维码更新后再扫。

4. **Wi-Fi / 蓝牙关闭时的合规行为**  
   - 检测到 Wi-Fi 关闭时，始终调用公开 API `WifiManager.setWifiEnabled(true)`（保留 `CHANGE_WIFI_STATE`），并轮询直到开启或超时。系统若弹出确认框，应用会继续等待用户操作。  
   - **目标 API 35**：按 Android 文档，面向 Q/29 及以上的普通应用调用该接口会得到 `false`，无法像系统应用那样静默打开 Wi-Fi。若轮询后仍关闭，再引导用户打开系统 Wi-Fi 面板（`Settings.Panel.ACTION_WIFI`），返回后自动继续发送/接收。  
   - **未降低 `targetSdk` 到 28**：面向 P/28 及以下时，第三方应用有机会让系统接受该请求（近年不少版本会弹出确认框而非静默打开）。但降到 28 会在 Android 13+ 失去 `NEARBY_WIFI_DEVICES` 而改回强制申请位置权限，也会失去面向 33+ 的通知运行时权限语义，以及面向 34+ 的前台服务类型约束。这些回退比「偶尔能请求开 Wi-Fi」更伤现有传输能力，因此保持 `compileSdk 35` / `targetSdk 35` / `minSdk 26`。  
   - **蓝牙**：通过系统 `ACTION_REQUEST_ENABLE` 请求开启，不静默开关。  
   - 不使用隐藏 API、shell 或特权绕过。

5. **VPN 兼容（含 FlClash 等）**  
   - 检测 `TRANSPORT_VPN`  
   - 套接字绑定到 Wi-Fi / 临时直连 `Network`  
   - 失败时给出中文原因，并提示把本应用加入 VPN 绕过名单

   **FlClash / Clash Meta 建议：** 把 `xin.shaohang.fastdrop` 加入绕过/黑名单；仍失败则暂时关闭 VPN。

6. **自动清理**  
   结束/取消后关闭 TCP、热点/P2P、NSD、BLE 广播/扫描、NetworkCallback，并清理未完成的 MediaStore 写入。

## 权限说明

运行时会按系统版本申请必要权限：

| 权限 | 用途 |
| --- | --- |
| 相机 | 接收方扫描二维码（备用） |
| `NEARBY_WIFI_DEVICES`（Android 13+） | 创建或加入临时直连 Wi-Fi |
| `ACCESS_FINE_LOCATION`（Android 8–12） | 热点 / P2P / 旧版蓝牙扫描 |
| `BLUETOOTH_SCAN` / `ADVERTISE` / `CONNECT`（Android 12+） | BLE 附近发现与会话交换 |
| 通知权限（Android 13+） | 前台传输服务 |
| 存储权限（Android 8–9） | 将接收文件写入公共下载目录 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_CONNECTED_DEVICE` / `FOREGROUND_SERVICE_DATA_SYNC` | Android 14/15 前台服务类型声明 |

本应用不收集位置信息。部分机型在创建临时热点或扫描附近设备时仍要求打开系统位置服务。选文件走系统文档选择器（SAF），无需相册读写权限。

## 使用步骤

1. 两台 Android 手机都安装本应用，并打开 Wi-Fi（无需连接任何路由器）。跨网络免扫码时请同时打开蓝牙。
2. 可在首页查看 / 修改本机显示名。
3. 发送方打开「面对面快传」，点「发送文件」，授予权限后选择要发送的文件。
4. 发送方进入等待页后，接收方点「接收文件」，在「附近设备」中点选对方显示名；也可扫描二维码。
5. 若系统弹出“连接到设备 / 临时网络”确认框，请允许。
6. 等待传输完成。接收文件位于 `下载/面对面快传/`。
7. 如连接失败且手机开着 VPN，请将本应用加入 VPN 绕过名单，或暂时关闭 VPN 后重试。

## 已知限制

- Compose `painterResource` 只支持 VectorDrawable / PNG / WebP。首页 Logo 必须是矢量或位图，不能用 `layer-list`。
- 面向 Android 15（API 35）的普通安装无法静默打开 Wi-Fi：应用会先请求开启并等待；若系统拒绝，用户需在系统面板中打开。
- 部分 OEM 文件管理器无法直接打开 `Download/面对面快传` 目录；此时应用会回退到下载目录或提示路径。
- 纯 Wi-Fi Direct 对等设备在未完成系统级协商时，仍可能无法自动交换连接信息；跨网络免扫码请依赖 **蓝牙 LE**。
- 部分 OEM 对 BLE 广播 / LocalOnlyHotspot / WifiNetworkSpecifier 有额外限制；失败时请靠近对方、关闭 VPN，或改用扫码。
- 发现超时未找到设备时，界面会给出中文原因（权限、Wi-Fi/蓝牙关闭、对方未开始发送等）。

## 构建

环境要求：

- JDK 17 或更高版本
- Android SDK，已安装 `platforms;android-35` 与对应 build-tools

在项目根目录执行：

```bash
./gradlew test
./gradlew assembleDebug
```

Debug APK 输出路径：

```text
app/build/outputs/apk/debug/app-debug.apk
```

CI：每次 push / PR 会在 GitHub Actions 运行单元测试与 `assembleDebug`，并上传 debug APK 产物（见 `.github/workflows/android-ci.yml`）。

## 项目结构

```text
app/src/main/java/xin/shaohang/fastdrop/
  core/         二维码载荷、传输协议、校验和、文件名消毒、状态机
  net/          临时热点、Wi-Fi Direct、NSD、BLE 发现、入网、VPN 检测与套接字绑定
  data/         显示名、文件选择、接收落盘、传输记录
  session/      发送/接收会话编排
  service/      前台传输服务（connectedDevice|dataSync）
  ui/           Jetpack Compose 界面与扫码
```

## 许可证

本项目基于 [MIT License](LICENSE) 开源。

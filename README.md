# 面对面快传

「面对面快传」是一款原生 Android 应用，用于两台手机之间的一次性面对面文件传输。无需广告、登录或云端中转，也无需两台设备处于同一局域网，更不必手动打开系统热点或输入 Wi-Fi 密码。

仓库：[`https://github.com/shy1118999/fastdropl`](https://github.com/shy1118999/fastdropl)  
应用包名：`xin.shaohang.fastdrop`  
最低系统：Android 8.0（API 26）  
目标系统：Android 15（API 35）

## 核心功能

- 首页仅保留「发送文件」「接收文件」和「传输记录」
- 支持照片、视频、APK 以及任意文件，按原文件直传，不做压缩
- 发送方自动创建临时直连通道，并在屏幕上显示二维码
- 接收方使用内置相机扫码，系统自动加入该临时网络
- 本地 TCP 流式传输，实时显示进度与速度（MB/s），支持取消
- 每个文件传输完成后进行 SHA-256 校验
- 接收文件保存到 `下载/面对面快传/`，文件名自动消毒并处理重名
- 传输过程运行在前台服务中（`connectedDevice|dataSync`），屏幕变暗后仍可继续
- 传输记录保存在本机，可点按打开已发送或已接收的文件
- 传输结束或取消后，自动关闭服务、释放热点与网络回调，并恢复手机原来的网络

## 连接与 VPN 绕过架构

面对面传输不依赖云端中转。连接策略如下：

1. **同一局域网优先**  
   若发送方已连上 Wi-Fi 并拿到局域网 IPv4，则直接在本机监听 TCP，通过 NSD/mDNS（`_fastdrop._tcp`）广播自己，并生成「局域网」二维码。接收方点选附近设备或扫码后，**不会**再去连临时热点，而是直接 TCP 连接。

2. **不在同一网络时用临时 Wi-Fi**  
   若发送方没有可用局域网，或用户点了「改用临时 Wi-Fi」：优先 `WifiManager.startLocalOnlyHotspot()`；失败则回退 `WifiP2pManager.createGroup()`。二维码携带 SSID/密码/IP/端口/令牌。接收方用 `WifiNetworkSpecifier`（Android 10+）加入后再 TCP 传输。

3. **附近设备**  
   - 同一局域网：NSD 发现，点选即可连接（等价于扫码）。  
   - 跨网络：展示 Wi-Fi Direct 附近设备列表作参考；完整传文件仍以扫码 + 临时 Wi-Fi 为准。

4. **VPN 兼容（含 FlClash 等）**  
   - 检测 `TRANSPORT_VPN`  
   - 套接字绑定到 Wi-Fi / 临时直连 `Network`  
   - 失败时给出中文原因，并提示把本应用加入 VPN 绕过名单

   **FlClash / Clash Meta 建议：** 把 `xin.shaohang.fastdrop` 加入绕过/黑名单；仍失败则暂时关闭 VPN。

5. **自动清理**  
   结束/取消后关闭 TCP、热点/P2P、NSD、NetworkCallback，并清理未完成的 MediaStore 写入。

## 权限说明

运行时会按系统版本申请必要权限：

| 权限 | 用途 |
| --- | --- |
| 相机 | 接收方扫描二维码 |
| `NEARBY_WIFI_DEVICES`（Android 13+） | 创建或加入临时直连 Wi-Fi |
| `ACCESS_FINE_LOCATION`（Android 8–12） | 系统要求的热点 / P2P 能力 |
| 通知权限（Android 13+） | 前台传输服务 |
| 存储权限（Android 8–9） | 将接收文件写入公共下载目录 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_CONNECTED_DEVICE` / `FOREGROUND_SERVICE_DATA_SYNC` | Android 14/15 前台服务类型声明 |

本应用不收集位置信息。部分机型在创建临时热点时仍要求打开系统位置服务。选文件走系统文档选择器（SAF），无需相册读写权限。

## 使用步骤

1. 两台 Android 手机都安装本应用，并打开 Wi-Fi（无需连接任何路由器）。
2. 发送方打开「面对面快传」，点「发送文件」，授予权限后选择要发送的文件。
3. 发送方屏幕出现二维码后，接收方点「接收文件」，扫描该二维码。
4. 若系统弹出“连接到设备 / 临时网络”确认框，请允许。
5. 等待传输完成。接收文件位于 `下载/面对面快传/`。
6. 如连接失败且手机开着 VPN，请将本应用加入 VPN 绕过名单，或暂时关闭 VPN 后重试。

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
  net/          临时热点、Wi-Fi Direct、扫码后入网、VPN 检测与套接字绑定
  data/         文件选择、接收落盘、传输记录
  session/      发送/接收会话编排
  service/      前台传输服务（connectedDevice|dataSync）
  ui/           Jetpack Compose 界面与扫码
```

## 许可证

本项目基于 [MIT License](LICENSE) 开源。

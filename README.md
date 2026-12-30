# 递一下

两台 Android 手机面对面传文件和文字：无账号、无云端，不用手动开热点或输密码。

应用包名 `xin.shaohang.fastdrop`，支持 Android 8.0（API 26）及以上，目标 API 35。

## 怎么用

1. 两台手机都安装本应用。
2. 发送方点「发送」并选文件（也可在相册、文件管理器里用系统「分享」）；传文字或链接则点「发送文字」，从别的应用分享文字进来也一样。长按应用图标可直接进「发送」或「接收」。
3. 接收方点「接收」，扫发送方屏幕上的二维码，或在列表里点对方的名字（此时发送方需点「允许」）。
4. 收到的文件在 `下载/递一下/`；收到的文字直接显示在屏幕上，可复制。两端都能在「传输记录」里再次查看。

系统提示「连接到设备」时点「连接」。开着 VPN 时传输可能被拦截，建议先关闭。

## 工作方式

发送端同时提供同一局域网直连和临时热点，接收端先试局域网，连不通再加入热点。设计、安全边界与验收清单见 [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md)。

传输内容未加密，请勿在不可信网络中传敏感文件。

2.0 与 1.x 的协议和二维码不兼容，两台手机需一起升级。

## 构建

需要 JDK 17 和 Android SDK（`platforms;android-35`）。

```bash
./gradlew test lintDebug assembleDebug
```

APK 输出在 `app/build/outputs/apk/debug/app-debug.apk`。

## 代码结构

```text
app/src/main/java/xin/shaohang/fastdrop/
  core/     会话信息、传输协议、蓝牙广播格式（纯 Kotlin，有单元测试）
  net/      热点、入网、连接竞速、NSD、蓝牙
  data/     显示名、选取与接收文件、传输记录
  session/  发送与接收流程
  service/  前台服务
  ui/       Compose 界面
```

## 许可证

[MIT](LICENSE)

# 拾光安装指南 · 供 AI Agent 执行

收到安装请求后，按用户指定的范围执行。使用已发布的 APK 即可，无需构建源码、运行仓库脚本或安装 Termux。只在需要识别设备、授权、输入密码或确认备份范围时让用户接手。每次说明当前屏幕上要做的动作，完成后继续。

如果无法操作用户的电脑或手机，明确说明当前能力，给出[手动安装入口](https://github.com/Trite-Jia/ShiGuang#手动安装)，逐步引导。先确认当前终端能访问用户连接的设备。

## 1. 确定任务与设备

| 用户目标 | 应执行的操作 |
| --- | --- |
| 首次完整部署 | 在存储设备安装拾光管家，在备份设备安装拾光相册，完成建服、连接和登录验证 |
| 连接已有服务 | 仅在指定客户端安装相册，向管理员获取连接信息，保留服务器现状 |
| 管理已有服务 | 在指定设备安装管家，选「连接已有服务器」，无需文件管理权限 |
| 升级 | 仅升级指定设备上已安装且版本较低的拾光应用，等正在进行的备份结束后再升级管家 |

先检查本机是否已有 `adb`。找不到时检查 Android SDK 的 `platform-tools` 目录，仍缺少时可从 [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools) 获取对应系统的工具，解压到临时目录并使用完整路径。无需安装 Android Studio。

请用户用数据线连接并解锁手机，开启开发者选项中的 USB 调试，只信任当前电脑。运行以下命令。

```sh
adb devices -l
```

- 根据用户指定的型号或设备标识确定角色。没有指定时，列出型号和序列号末四位，一次问清哪部存储、哪部备份。两部同型号时让用户逐台接入。只有一根线时可先完成服务端，再接客户端。
- 仅处理已确认且状态为 `device` 的目标。`unauthorized` 时请用户确认调试授权。`offline` 时等待启动、检查数据线并重新列出设备。禁止根据排列顺序选设备，禁止自动转向其他在线设备。
- 下文的 `SERIAL`、`ADMIN_SERIAL` 和 `CLIENT_SERIAL` 均为占位符。替换成已确认的完整序列号，每条设备命令都带 `-s`。`ADMIN_SERIAL` 对应安装管家的手机，`CLIENT_SERIAL` 对应安装相册的手机。每次换线后重新核对。

```sh
adb -s SERIAL shell getprop sys.boot_completed
adb -s SERIAL shell getprop ro.build.version.sdk
adb -s SERIAL shell pm path cn.home.shiguang.admin
adb -s SERIAL shell pm path cn.home.shiguang
```

等待启动标记为 `1`。最低 SDK 为 `30`（Android 11）。`pm path` 返回 APK 路径表示已安装，先用第 3 节的 `dumpsys package` 查询版本。已有服务必须保留账号、证书和相册目录，跳过创建流程。

## 2. 获取并校验发布包

在临时工作目录获取官方仓库的同一份快照。下面的命令适用于已安装 Git 的电脑。目标目录须为空或尚未创建。

```sh
git clone --depth 1 --branch main --single-branch https://github.com/Trite-Jia/ShiGuang.git shiguang-install
cd shiguang-install
git rev-parse HEAD
```

没有 Git 时，读取 [updates.json](https://raw.githubusercontent.com/Trite-Jia/ShiGuang/main/apk/updates.json) 中的 `tag`，从 `https://github.com/Trite-Jia/ShiGuang/releases/download/TAG/文件名` 下载对应版本的 APK 和 `SHA256SUMS.txt`。确认 `TAG` 符合 `vX.Y.Z` 版本格式并替换为清单中的实际标签，文件放入临时目录的 `apk/` 下。若发布尚未完成，等待同一版本的文件就绪，勿混用其他版本。

| 应用 | 相对路径 | Android 包名及清单键 |
| --- | --- | --- |
| 拾光管家 | `apk/Shiguang-Admin.apk` | `cn.home.shiguang.admin` |
| 拾光相册 | `apk/Shiguang.apk` | `cn.home.shiguang` |

每个待安装文件都要核对字节数和 SHA-256，须同时匹配 `apk/updates.json` 对应条目的 `size`、`sha256` 和 `apk/SHA256SUMS.txt`。可使用 PowerShell 的 `Get-FileHash -Algorithm SHA256`、Linux 的 `sha256sum` 或 macOS 的 `shasum -a 256`。任何不匹配都停止安装该文件。

若已有 Android SDK Build Tools，再用 `apksigner verify --print-certs` 和 `aapt2 dump badging` 核对签名、包名、`versionCode` 和 `versionName`。两款官方 APK 的签名证书 SHA-256 均为 `0f351c8e8362be95b4da3a1628723e2475d1f0014826ca6a4cf4beebd5c3c196`。验证失败时停止，不重新签名。

## 3. 安装并启动

只执行用户需要的设备分支。已安装版本与清单中的 `code` 相同则跳过安装。已装版本更高则保留，不降级。安装管家更新会短暂中断服务。安装命令须返回 `Success` 才继续。若系统在手机上请求确认，请用户在设备上操作。

**服务端或远程管理端**

```sh
adb -s ADMIN_SERIAL install -r apk/Shiguang-Admin.apk
adb -s ADMIN_SERIAL shell dumpsys package cn.home.shiguang.admin
adb -s ADMIN_SERIAL shell am start -W -n cn.home.shiguang.admin/.Main
```

**客户端**

```sh
adb -s CLIENT_SERIAL install -r apk/Shiguang.apk
adb -s CLIENT_SERIAL shell dumpsys package cn.home.shiguang
adb -s CLIENT_SERIAL shell am start -W -n cn.home.shiguang/.Main
```

从输出核对 `versionCode`、`versionName` 和启动结果。遇到签名冲突、空间不足或安装限制时，保留现有应用，报告具体原因。不要卸载、清除数据、强制降级、绕过系统确认或批量授予权限。

## 4. 配置和连接

用可用的设备操作工具按界面文字执行。若无法读取屏幕，请用户在手机上完成当前步骤并确认结果。密码只由用户在手机中输入，不收集密码、锁屏凭据、恢复码或含凭据的截图，不把敏感内容写进命令、聊天或日志。

1. **网络**。确认两端连接到同一可互访的 Wi-Fi 私网 IPv4 子网，避开访客隔离。建议为服务端保留当前 IP。无需端口转发。
2. **新建服务**。只在用户指定的存储设备选择「在本机创建服务器」。解释「管理所有文件」也可访问其他共享文件，让用户点「前往授权」并在系统设置中确认。返回后核对 IP、可用空间和目录状态。出现已有目录或现有服务时停止创建，保留数据。
3. **本机设置密码**。点「下一步 · 设置账号」。请用户输入至少 10 个字符的管理密码、第一个个人账号和不同的至少 6 个字符的个人密码。点「创建并启动」，等待服务上线。提示按需开启通知、自启动和后台运行。
4. **验证服务器身份**。从管家「概览 → 连接信息」取得 IP 和 16 位校验码，也可直接粘贴完整连接信息。在相册或远程管家点「验证并连接」。只有原服务明确使用旧版证书时才选「连接旧版固定地址服务」。校验失败时核对地址、设备时间和服务端原始信息，不跳过验证。
5. **登录**。相册使用个人账号，远程管家使用管理密码。让用户在对应手机上输入。首次仅验证连接可选「仅浏览」。已有账号升级时保留原登录和备份设置。
6. **按需备份**。开启后会上传 `DCIM/Camera` 内已有和新拍的照片及视频。只有用户同意这个范围，才引导开启备份和授权媒体访问。用户只要求浏览时，不开启上传。

## 5. 验收并交付

- 核对实际安装的应用、版本和启动状态。服务端应在管家概览中显示主服务与扩展服务均已运行。远程管理应能登录并查看概览。
- 客户端成功登录并刷新「云端」即可确认连接。新账号显示 0 项也正常。若用户开启备份，可请用户拍一张测试照片，点「备份 → 立即备份」，确认「云端」可打开且「本机」显示「已备份」。不删除任何文件。
- 分别报告每台设备的角色、版本、连接和备份验证结果。区分已通过、未测试与待用户操作的项目。仅安装成功时不能宣称服务已上线或备份已完成。
- 如 USB 调试仅为安装而开启，提醒用户完成后可关闭。服务运行无需连接电脑。

更多说明见[权限和后台设置](https://github.com/Trite-Jia/ShiGuang#权限和后台设置)与[常见问题](https://github.com/Trite-Jia/ShiGuang#常见问题)。

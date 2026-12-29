# 拾光 · ShiGuang

为家里的 Android 手机设计的局域网相册。A97 运行拾光管家，家人的手机安装拾光相册。

## 下载

| 应用 | 适用设备 | 版本 | 安装包 |
| --- | --- | --- | --- |
| 拾光相册 | 家人的日常手机，Android 11 及以上 | 1.8.1 | [下载相册 APK](https://github.com/Trite-Jia/ShiGuang/releases/latest/download/Shiguang.apk) |
| 拾光管家 | 已配置好的 A97 或管理员手机 | 2.0.5 | [下载管家 APK](https://github.com/Trite-Jia/ShiGuang/releases/latest/download/Shiguang-Admin.apk) |

[版本记录与历史下载](https://github.com/Trite-Jia/ShiGuang/releases) · [SHA-256 校验值](apk/SHA256SUMS.txt)

**升级请直接覆盖安装。请勿卸载 A97 上的管家或清除其数据。** 管家的应用数据中包含家庭账号配置和服务证书。首次安装 APK 时，请确认来源，再按系统提示操作。

## 以后怎样更新

相册 1.8 和管家 2.0.4 起支持应用内更新，更早的版本请先手动覆盖安装。应用在打开时自动检查自己的版本。成功检查后 24 小时内不再自动请求，失败后至少等一小时再尝试。自动检查失败不会打断局域网使用。

- 相册在「备份 → 检查更新」，管家在「设置 → 检查更新」。两个登录页也有入口。可以立即检查或关闭自动检查。
- 检查[公开版本清单](apk/updates.json)和下载 APK 都优先通过 HTTPS 访问 `api.github.com`，连接失败或遇到限流时自动改用 `raw.githubusercontent.com`。请求不会附带家庭相册账号、照片或密码。应用不会为更新而在后台常驻。
- 点击「下载更新」后，应用按版本标签下载对应的 APK，核对 SHA-256、包名、版本和原安装签名。首次使用时 Android 可能要求允许当前应用安装软件。最终安装仍需用户确认，完成后可关闭此权限。
- A97 上安装管家更新会短暂停服，尽量避开备份时段。若 GitHub 无法访问，可用电脑下载上方 APK 后传到手机覆盖安装。

## 日常使用

- **相册**　连上家里的 Wi-Fi，用个人账号登录。「云端」按时间浏览照片和视频，「备份」可开启相机目录自动上传。「本机」显示已获授权的照片和视频，缓存备份状态。删除本机内容前会在线核对两端原件，再交给 Android 确认移入本机回收站。
- **管家**　查看服务状态，管理家庭账号、密码、回收站相关服务与视频转码。公开版创建账号时需要自行输入密码。已有账号不会因覆盖安装而被重置。
- **网络与权限**　保持 A97 连接已绑定地址的家庭 Wi-Fi，允许开机启动和后台运行，关闭系统的睡眠待机优化。只有承担存储服务的手机需要管理共享文件。勿将服务端口映射到公网。管理员能查看家庭云端原件，重要内容请另做独立备份。

## 适用范围

这是特定家庭部署的源码和安装包，依赖已初始化的管家、固定局域网地址与配套的公开 CA。直接安装到一部新手机上不会自动创建服务器。其他部署需要自行配置地址、证书和初始化流程。仓库不提供家庭照片、账号库、服务器私钥和 APK 签名私钥。

## 源码与构建

- [album](album/) 是原生 Java 客户端，包含 MediaStore 本机时间线、备份状态索引、上传任务与播放器。
- [admin](admin/) 是原生 Java 管家，包含前台服务、账号、预览与视频转码。第三方依赖 scrypt 1.4.0 附有 [Apache 2.0 许可证](admin/lib/LICENSE-2.0.txt)。
- [apk](apk/) 存放已签名的安装包和校验值。

Windows 需要 Python 3.10+、JDK 17+、Android SDK Build Tools 36.0.0，以及 android-37.0 或 android-36 平台。将 SDK 路径设置为 ANDROID_HOME，在仓库根目录运行以下命令。

```powershell
python album/build.py
python admin/build.py
```

编译结果在 bin 下。首次本地构建会在 private-signing 下创建开发密钥。已有正式签名材料的维护者可用 SHIGUANG_SIGNING_DIR 指向仓库外的密钥目录。安装到已有设备需要与原版相同的签名。不要将该目录提交到 Git。

## 维护者发布流程

1. 更新相应模块的 versionCode、versionName 和 build.py 中的输出文件名。修改 [tools/notes.json](tools/notes.json) 与 [RELEASE.md](RELEASE.md)，更新本页版本表。
2. 在仓库根目录设置 SHIGUANG_SIGNING_DIR，执行 `python tools/prepare.py vX.Y.Z`。将示例参数替换为新版本标签，如 v1.9.0。该脚本构建两个应用，检查原签名与包版本，生成 apk 目录的安装包、校验值和更新清单。
3. 核查并提交源码和 apk 目录的变更，给同一提交打上清单中的版本标签，将 main 与该标签一同推送到 GitHub。不要移动已发布的标签。GitHub Actions 从标签发布已签名的附件。应用可直接按标签获取文件，无需等待 Actions 完成。

签名过程只在本机进行。GitHub 不需要保管任何签名私钥。每个应用使用自己的 versionCode 判断是否更新，发布标签标识两个应用对应的源码快照。

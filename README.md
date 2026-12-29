# 拾光 · ShiGuang

为家里的 Android 手机设计的局域网相册。A97 运行拾光管家，家人的手机安装拾光相册。

## 下载

| 应用 | 适用设备 | 版本 | 安装包 |
| --- | --- | --- | --- |
| 拾光相册 | 家人的日常手机，Android 11 及以上 | 1.7 | [下载相册 APK](https://github.com/Trite-Jia/ShiGuang/raw/refs/heads/main/apk/Shiguang.apk) |
| 拾光管家 | 已配置好的 A97 或管理员手机 | 2.0.3 | [下载管家 APK](https://github.com/Trite-Jia/ShiGuang/raw/refs/heads/main/apk/Shiguang-Admin.apk) |

[版本记录与历史下载](https://github.com/Trite-Jia/ShiGuang/releases) · [SHA-256 校验值](apk/SHA256SUMS.txt)

**升级请直接覆盖安装。请勿卸载 A97 上的管家或清除其数据。** 管家的应用数据中包含家庭账号配置和服务证书。首次安装 APK 时，请确认来源，再按系统提示操作。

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

维护者更新源码和版本号后，用正式密钥打包，更新 apk 目录内的两个安装包及校验值，提交到 main。推送以 v 开头的版本标签时，GitHub Actions 校验并发布对应版本的安装包。签名过程只在本机进行。

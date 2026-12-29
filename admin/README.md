# 拾光管家 2.1.1（A97 内置相册服务）

## 构建

Windows、Python 3.10+、JDK 17+、Android SDK build-tools 36.0.0 和 platforms/android-37.0 或 android-36。设置 ANDROID_HOME 后在此目录执行 `python build.py`。安装包在上一级 bin 中。覆盖安装需要工作区已有的 private-signing 材料，源码包没有签名私钥、服务器私钥、家庭密码或测试用证书私钥。

随附的 lib/scrypt.jar 为 Maven Central 的 com.lambdaworks:scrypt:1.4.0，许可证为 Apache 2.0，见 lib/LICENSE-2.0.txt。构建时检查依赖的 SHA-256，运行时调用纯 Java 的 SCrypt.scryptJ。应用资源中的 homeca.crt 是家庭公开 CA。

## 运行

- Host.java 在用户启动、完成开机和覆盖升级时尝试开启前台服务。每 12 秒检查网卡和监听端口，存储或权限不可用时等待恢复。只监听 A97 的家庭 Wi-Fi 地址 192.168.0.100。Boot.java 处理开机和覆盖更新广播。
- Http.java、Album.java 和 Accounts.java 实现局域网相册兼容接口和独立管家接口。目录按账号隔离，manager 只有相册的全库读取权限。视频、备份和媒体操作兼容拾光相册 1.5 至 1.11.0。Uploads.java 按账号和上传标识隔离临时分片，落盘并校验后再提交。传输期间延后后台预览处理，空闲约 12 秒后继续。
- 新版 /stage 只向分片目录写入临时数据，/seal 核对总长度和整份 SHA-256 后才移入个人相册。最多保留 16 个内存校验状态。服务重启、状态淘汰或临时文件属性变化后，按需从磁盘重建。/chunk 支持旧客户端。
- /batch 先传 4 字节大端元数据长度和 UTF-8 JSON 数组，再按序传原件。上限为 8 项，每项 2 MiB，合计 6 MiB。服务按文件返回确认结果。同一批次可以部分成功。
- 播放副本只生成最高 1080p 的版本，保留旧版播放接口。
- SpeedTest.java 在 3924 端口提供登录后可用的局域网诊断。写盘测试使用分片目录中的独立临时文件，写入 8 MiB 并同步后清理。两次写盘测试至少间隔 15 秒。
- 3924 的 /fingerprints 只允许个人账号核对当前目录的原件，每批最多 32 项。fresh=true 时忽略缓存，完整读取并核对前后元数据。/health 和 /bin 返回 fingerprints 能力标记。网页只提供简单浏览，未提供 WebDAV。
- Vault.java 使用 Android Keystore 保护应用私有配置，读入原相册的 scrypt 验证记录。原照片和回收站继续使用共享存储的既有目录。正式部署需要 A97 的文件管理、通知及后台运行权限。
- Previews.java 和 Transcode.java 管理缓存、Android 媒体解码和 AVC 编码。转码保留 AAC，遇到不支持的格式回退原件。
- Transfer.java 与 handoff.py 仅用于原 A97 从 1.0 迁移到内置服务的单次操作。脚本模板需由部署方将 @PUBLIC@ 替换为本次接收服务输出的公钥、@RESULT@ 替换为本次空闲结果文件名。用 A97 本地回环 TLS 传输，临时公钥只用于验证接收方，旧服务的开机入口在确认准备就绪后移入 ~/.a97/before-native。已迁移设备勿重跑。
- 管家 2.1.1 沿用旧目录的主机部署方案，应用私有数据仍是恢复当前账号状态和证书所必需的。请勿卸载、清除应用数据或混用不同存储模式的内部测试包。

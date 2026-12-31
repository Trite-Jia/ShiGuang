# 拾光管家 3.0.0 · 服务端与远程管理

拾光管家内置相册服务。同一款应用也可以安装到管理员的日常手机上，通过家庭 Wi-Fi 管理已初始化的服务端。安装、权限和使用步骤见[项目首页](../README.md)。

首次启动由 [Setup.java](src/Setup.java) 引导创建本机服务或连接已有服务器。新建服务使用 [Provision.java](src/Provision.java) 在 Android Keystore 中生成本机 TLS 密钥和证书，配置由 Vault 加密保存。服务端在 `Documents/ShiGuang/Albums` 下建立个人目录。相册和远程管家通过 [HomeLink.java](../shared/HomeLink.java) 验证指纹。新部署请使用拾光相册 1.12.0 或更高版本。

## 构建

按[Windows 源码构建](../README.md#windows-源码构建)准备环境后，在本目录执行 `python build.py`。安装包生成在仓库根目录的 `bin/`。覆盖安装需要相同签名。仓库不包含签名私钥、服务器私钥或家庭密码。

随附的 lib/scrypt.jar 为 Maven Central 的 com.lambdaworks:scrypt:1.4.0，许可证为 Apache 2.0，见 lib/LICENSE-2.0.txt。构建时检查依赖的 SHA-256，运行时调用纯 Java 的 SCrypt.scryptJ。应用资源中的 homeca.crt 仅用于兼容旧版固定地址服务。

## 运行

- Host.java 在用户启动、完成开机和覆盖升级时尝试开启前台服务。每 12 秒检查网卡和监听端口，存储或权限不可用时等待恢复。仅监听配置的家庭 Wi-Fi 地址。新部署按网卡前缀限制同一子网的客户端。Boot.java 处理开机和覆盖更新广播。
- Http.java、Album.java 和 Accounts.java 实现局域网相册兼容接口和独立管家接口。目录按账号隔离，manager 只有相册的全库读取权限。视频、备份和媒体操作兼容拾光相册 1.5 至 1.12.0（旧地址模式）。Uploads.java 按账号和上传标识隔离临时分片，落盘并校验后再提交。传输期间延后后台预览处理，空闲约 12 秒后继续。
- 新版 /stage 只向分片目录写入临时数据，/seal 核对总长度和整份 SHA-256 后才移入个人相册。最多保留 16 个内存校验状态。服务重启、状态淘汰或临时文件属性变化后，按需从磁盘重建。/chunk 支持旧客户端。
- /batch 先传 4 字节大端元数据长度和 UTF-8 JSON 数组，再按序传原件。上限为 8 项，每项 2 MiB，合计 6 MiB。服务按文件返回确认结果。同一批次可以部分成功。
- 播放副本只生成最高 1080p 的版本，保留旧版播放接口。
- SpeedTest.java 在 3924 端口提供登录后可用的局域网诊断。写盘测试使用分片目录中的独立临时文件，写入 8 MiB 并同步后清理。两次写盘测试至少间隔 15 秒。
- 3924 的 /fingerprints 只允许个人账号核对当前目录的原件，每批最多 32 项。fresh=true 时忽略缓存，完整读取并核对前后元数据。/health 和 /bin 返回 fingerprints 能力标记。网页只提供简单浏览，未提供 WebDAV。
- Vault.java 使用 Android Keystore 保护应用私有配置，读入原相册的 scrypt 验证记录。原照片和回收站继续使用共享存储的既有目录。运行服务端需要「管理所有文件」权限，建议允许通知、自启动及后台运行。仅远程管理时无需文件管理权限。
- Previews.java 和 Transcode.java 管理缓存、Android 媒体解码和 AVC 编码。转码保留 AAC，遇到不支持的格式回退原件。
- Transfer.java 与 handoff.py 只用于将旧版 Termux 服务迁移到同一部手机上的内置服务。脚本依赖旧部署的 SGAdmin 模块、账号库和证书，不能单独初始化新设备。脚本模板需由部署方将 @PUBLIC@ 替换为本次接收服务输出的公钥、@RESULT@ 替换为本次空闲结果文件名。通过服务端手机的本地回环连接进行 TLS 传输，临时公钥只用于验证接收方，旧服务的开机入口在确认准备就绪后移入旧配置目录下的 `before-native/`。已迁移设备勿重跑。
- 已迁移的管家沿用迁移前的存储目录，应用私有数据仍是恢复当前账号状态和证书所必需的。请勿卸载、清除应用数据或混用不同存储模式的内部测试包。

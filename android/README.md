# Su Downloader · Android 版

适用于 Android 7.0（API 24）及以上的 ARM64 手机。Flutter 提供界面，Kotlin 负责下载和后台服务。APK 内置 yt-dlp、FFmpeg 和所需运行时，无需在手机上单独安装。

## 安装与升级

| 安装包 | 应用 ID | 数据关系 |
| --- | --- | --- |
| 本地 Flutter 签名 Release | `com.su.downloader.preview` | 沿用 Flutter 预览版的应用身份和签名 |
| [旧 Compose v1.6.0 发布包](https://github.com/Su457/Su-Downloader/releases/tag/v1.6.0) | `com.su.downloader` | 与 Flutter 版分开存储 |

两个应用的桌面名称均可显示为 Su Downloader。升级 Flutter 版时，使用相同签名且版本兼容的 Release 覆盖安装。**不要先卸载或清除数据。** 如果系统提示签名或版本冲突，先核对包名、版本和签名。Debug 使用基础应用 ID，与旧 Compose 包同名，建议在隔离的模拟器上调试。

## 使用

- 粘贴链接或选择剪贴板建议，解析后选择视频、字幕、音频、画质和格式。解析失败时可展开详情，按提示检查登录、代理或存储。
- 抖音视频默认高清优先，也可选择极速优先（720p）并对结果单次高清重解析。实际画质取决于作品和站点返回。
- 支持抖音图集、X 多媒体、小红书图文与实况图。实况照片可按设备选择标准 Motion Photo 或 vivo/iQOO 格式。GIF 压缩尽量接近目标体积，无法保证上限。
- 队列支持暂停、继续、取消、重试和重启恢复。前台通知提供进度和任务操作。普通 yt-dlp 任务依赖保留的部分文件及源站支持续传。
- 历史可搜索和筛选。清空历史或仅删除记录会保留文件。选择“删除记录和文件”前请核对列出的媒体、字幕和图集目录。
- 设置中可调整并发、限速、目录、冲突策略、代理、主题和字号，也可检查 yt-dlp 更新。

### 存储与认证

默认将相对下载路径放在应用专属目录。Android 11 及以上开启公共下载并授予“所有文件访问”后，可写入公共目录，默认路径为 `Download/Su Downloader`。条件不满足时相对路径仍使用应用目录。

在“登录账号与 Cookie”中使用内置 WebView 登录。可检查本机凭证状态、到期提示，或单独清除指定站点凭证。本机检查无法保证远端登录仍有效。Cookie 保存在应用私有目录，请勿分享数据目录或带凭据的日志。

## 首次准备构建环境

仓库不分发 `tools/`、`local.properties`、密钥库和 APK。以下命令在仓库根目录的 PowerShell 中运行。

1. 按 [env.bat](env.bat) 指定的目录准备便携 JDK 21、Android SDK 和 Gradle。安装与 [应用构建配置](app/build.gradle.kts) 匹配的 SDK 平台、Build Tools 和 Platform Tools，并确认本地 SDK 路径有效。
2. 按 [Flutter 环境说明](../flutter_ui/README.md) 安装锁定版本的 Flutter SDK。首次构建需访问依赖仓库。
3. 运行需要的构建或检查。脚本先在 Flutter 模块执行 `pub get`，生成宿主引用的集成文件，再调用 Gradle。

```powershell
.\android\build.bat assembleDebug
.\android\build.bat testDebugUnitTest
```

Debug 另支持 x86_64 模拟器。修改抖音网页提取脚本时，可在安装 Node.js 的环境中运行 `node --test android/app/src/test/js/DouyinWebResolver.test.cjs`。

### 签名和交付

签名构建需要原有本地密钥库 `android/keystore/su-downloader.jks` 及对应凭据。通过安全渠道获取授权材料，勿提交、粘贴或打印密钥与口令。缺少密钥时仍可开发和测试 Debug 版本。

```powershell
.\android\封装.bat
```

[封装脚本](封装.bat) 构建签名 Release，从输出元数据读取版本名并复制到 `android/dist/SuDownloader-Flutter-v<版本名>.apk`。仅执行 `build.bat assembleRelease` 时，产物留在 Gradle 输出目录。版本配置、已构建 APK 和已发布安装包分别核实。

参见[变更记录](CHANGELOG.md)、[架构说明](../docs/架构说明.md)和[迁移决策](../docs/decisions/android-flutter-migration.md)。

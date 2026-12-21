# Su Downloader · Android 版

与 Windows 桌面版同源的安卓端视频/音频下载器。采用 Flutter 界面和 Kotlin 原生下载引擎，
下载引擎为 [youtubedl-android](https://github.com/yausername/youtubedl-android) 0.18.1
(内置 yt-dlp + FFmpeg + QuickJS 运行时,YouTube 的 JS 挑战可直接解析)。

## 交付物

- **`dist/SuDownloader-Flutter-v<版本号>.apk`** 是本地构建的 Flutter 正式版。桌面名称为 `Su Downloader`，沿用原预览版的包名 `com.su.downloader.preview` 和签名。直接覆盖安装即可沿用原预览版的数据，请勿先卸载或清除数据。
- [GitHub v1.6.0](https://github.com/Su457/Su-Downloader/releases/tag/v1.6.0) 保留旧版 Compose 安装包。旧版包名为 `com.su.downloader`，数据独立。若同时安装，桌面上会有两个同名应用。
- 系统要求:Android 7.0(API 24)及以上,64 位 ARM 手机(`arm64-v8a`)。
- APK 内嵌 Python 解释器、FFmpeg、QuickJS(随包分发,免 root、免任何外部依赖)。

## 功能(与桌面版对齐)

- 下载队列:并发槽位(默认 2,可调 1–10)、暂停/继续(断点续传)/取消/重试/删除
- 新建任务:粘贴链接或一键填入剪贴板建议 → 解析封面/标题/作者/时长/预估大小 → 选内容(仅视频/视频+字幕/仅音频/MP3)、
  画质(自动最佳、2160p–480p)、格式(MP4/MKV/WEBM/MP3/FLAC);解析失败时按错误类型展示快捷引导与可展开技术详情
- 抖音视频:支持「高清优先」与「极速优先（720p）」双模式(默认高清优先)。短链采用逐跳预检(高清/图集拿到 ID 即停跳;极速模式顺带复用分享页 HTML 免重复请求,4s/6s 超时收紧),高清模式通过隐藏静音 WebView 读取桌面网页播放器高清流并支持移动分享页/yt-dlp 回退(下载阶段复用已缓存移动回退),极速模式解析后支持用规范链接单次「用高清重解析」。严格校验作品 ID,实际画质取决于原资源与站点返回
- 抖音图集:支持普通图集、GIF、实况图与混合图集；实况图可智能生成标准 Motion Photo 或 vivo/iQOO 相册格式；vivo/iQOO 输出会校正封面 EXIF、视频像素方向和 Display Matrix
- X/Twitter 多媒体:优先使用 X 官方 GraphQL(`TweetResultByRestId`,透传登录 Cookie 并支持匿名 `guest_token` 缓存与刷新),`api.fxtwitter.com` 兜底;支持多图、多视频、图文混合及循环动图(去重 `name=orig` 参数避免 404),单视频/单 GIF 有可用流时直出元数据免额外启动 yt-dlp 解析,MP4 动图可转换为标准 GIF
- GIF 输出控制:MP4 循环动图可按 5/10/20 MB 或自定义目标逐档压缩，并显示预估范围、压缩档和未达目标提示；原始 GIF 保持原文件
- 小红书图文:支持单图、多图、实况图和静态/实况混合图集；优先保存无水印原图，单个资源失败时自动刷新地址重试并继续保存其余内容；视频笔记继续使用 yt-dlp 下载；实况内容可智能生成标准 Motion Photo 或 vivo/iQOO 相册格式
- 历史记录:原生 SQLite 存储、搜索、类型/状态筛选、历史详情、失败重试、清空已结束
- 页面交互:Flutter 底部 NavigationDock 切换下载/历史/设置，保留各页状态；历史分类支持左右滑动、分段指示条联动、搜索及滚动位置保留，使用长按菜单和明确的记录/文件删除确认
- 设置:并发/重试/限速/站点自动分类/文件冲突策略(自动重命名·覆盖·跳过)/默认画质格式、
  代理(HTTP/HTTPS/SOCKS4/5)、抖音视频解析模式(高清优先/极速优先 720p)、yt-dlp 高级参数
- **智能代理分流**:Bilibili、抖音、小红书等国内页面与 CDN 默认直连；海外站点、在线封面、登录 WebView 和 yt-dlp 在线更新在代理开启时按统一规则分流
- **内置登录**:Flutter 嵌入原生 WebView 登录 YouTube/Bilibili/X/抖音/小红书及自定义站点,支持导出含 `HttpOnly`/`Secure`/路径与真实过期时间的 `cookies.txt`(旧版 WebView 自动兼容回退);抖音与小红书动态对齐本机 Chrome 主版本桌面 UA 与 `UserAgentMetadata`,抖音注入 1280px 桌面视口避免手机窄屏折叠扫码登录区,统一放开双指缩放并优先将手势交给 WebView;支持各站点本地凭证状态诊断、7 天到期预警及按站点精准清理(同步清理 WebView 对应站点数据)
- **前台服务**:常驻进度通知(暂停/取消按钮)、解析结果通知,息屏继续下载,重启后恢复未完成任务
- **外观与主题**:跟随系统/浅色/深色与纯黑(AMOLED)模式、8 套默认色与最多 32 个自定义主题色、4 种色彩风格(`vivid`/`tinted`/`soft`/`monochrome`)、Material You 动态取色(Android 12+)、3 档玻璃材质(无/标准/极效)、淡入/滑动导航动画与 `0.85`–`1.4` 连续字号缩放
- yt-dlp 在线升级(设置 → 引擎 → 检查更新)

## 存储

- 默认下载到应用专属目录(免任何存储权限,可在系统文件管理器查看)。
- 设置里可开启「保存到公共 Download」:会跳转系统授权页,授予"所有文件访问"后
  直接写入 `Download/Su Downloader`(未授权时自动回退应用目录)。

## 本机构建

工具链全部便携化放在 `tools/` 内(JDK 21 / Android SDK / Gradle 9.7.1 / Flutter),不污染系统:

双击 `封装.bat` 即可**一键封装**。脚本会准备 Flutter 依赖、构建签名正式包，并从构建结果读取版本号。
看到 `[DONE]` 后，按提示从 `dist` 取包。例如 1.6.3 版会生成 `SuDownloader-Flutter-v1.6.3.apk`。
可右键"发送到 → 桌面快捷方式"方便使用。中途不要关闭黑色窗口。

命令行方式(等效):

```bat
cd /d "D:\02_Project\Codex-project\Su Downloader\android"
build.bat assembleDebug    :: 调试包
build.bat assembleRelease  :: 签名正式包 → app\build\outputs\apk\release\
```

依赖走阿里云 Maven 镜像 + Maven Central。首次构建后 Gradle 缓存位于 `tools/gradle-home/`。

## 签名

- 密钥库:`keystore/su-downloader.jks`,别名 `sudownloader`
- 口令:`REDACTED_SIGNING_PASSWORD`(store 与 key 相同,请自行妥善保管;**后续升级版本必须用同一密钥签名**,
  否则手机上要先卸载旧版)

## 目录结构

```text
android/
├── build.bat / env.bat          # 一键构建脚本 + 便携环境变量
├── settings.gradle.kts 等       # Gradle 工程文件
├── app/                         # Android 模块源码
│   └── src/main/java/com/su/downloader/
│       ├── SuApp.kt             # Application:引擎初始化、恢复队列、通知渠道
│       ├── MainActivity.kt      # Flutter 界面入口
│       ├── data/                # 模型 / 配置(DataStore)/ 历史(SQLite)/ 恢复 / Cookie
│       ├── engine/              # yt-dlp、抖音/X/小红书多资源、代理分流、GIF/Motion Photo 与下载队列
│       ├── service/             # 前台服务与通知
│       └── platform/            # 连接 ../flutter_ui/lib 与原生功能
├── tools/                       # JDK / Android SDK / Gradle / Flutter(便携)
├── keystore/                    # 签名密钥
└── dist/SuDownloader-Flutter-v<版本号>.apk   # 交付物
```

## 已知差异(相对桌面版)

- 暂停 = 结束 yt-dlp 进程但保留 .part 文件;继续 = 断点续传(桌面版为进程内阻塞等待)。
- Cookie 不支持"从浏览器读取"(安卓沙箱限制),用内置 WebView 登录或导入 cookies.txt 替代。
- 遇到 YouTube「确认你不是机器人」:先在 App 内登录一次账号,或在设置里配置代理。

## 使用提醒

仅下载你有权保存的内容,遵守平台条款与当地法律;Cookie 是敏感登录凭据,不要分享 APK 之外的数据目录。

## 变更记录

当前开发内容、修复项目和真机验证状态见 [CHANGELOG.md](CHANGELOG.md)、[Android 开发记录](../docs/Android开发记录.md) 与 [Flutter 迁移记录](../docs/development/android-flutter-migration.md)；`v1.6.0` 的完整发布说明见 [`../docs/releases/v1.6.0.md`](../docs/releases/v1.6.0.md)，上一版 `v1.5.0` 记录继续保留在 [`../docs/releases/v1.5.0.md`](../docs/releases/v1.5.0.md)。

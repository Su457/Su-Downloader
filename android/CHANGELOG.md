# Su Downloader Android 变更记录

本文件记录 Android 客户端的用户可见变化。当前正式版本为 `v1.6.0`（`versionCode = 9`）。

## 1.6.0（2026-08-30）

### 新增

- 下载、历史和设置三页改用 Jetpack Compose `HorizontalPager`；手势滑页和底部导航使用同一 Pager 状态，选中项始终同步。
- 三页分别保留 `LazyListState`/`ScrollState`，横向切换后恢复原滚动位置；相邻页面保持预加载。
- 历史页新增顶部下拉聚焦搜索：列表已在顶部时继续下拉并松手，会定位搜索框、请求焦点并唤起键盘。
- 历史卡片左滑操作改为单卡互斥；列表滚动、横向切页、点击卡片或外部区域时自动收起。
- MP4 循环动图新增 GIF 目标体积压缩，可选 5 MB、10 MB、20 MB 或 1～200 MB 自定义目标。
- GIF 任务新增源格式/大小、预计输出区间、当前压缩档和最终未达目标提示。
- 抖音、小红书实况照片后处理新增 `合成实况 x/y` 阶段进度。

### 完善

- 移除旧的顶层自定义横向指针手势和三页导航栈跳转，统一交由 Pager 处理页面拖动和动画。
- 历史搜索词和筛选条件使用可保存 Compose 状态，页面重组后继续保留。
- 清空历史和删除单条记录改用统一自定义确认弹窗；明确区分“仅删除记录”和“删除记录与文件”，并提示同名字幕会随文件删除。
- GIF 标准转换继续使用最高 1080px、20 fps、256 色；压缩模式依据目标从 1080p/20 fps 逐步降低到 320p/10 fps。
- GIF 压缩最多尝试两档，首档超过目标时再执行下一档，并保留有效结果中体积更小的文件；异常或取消时清理所有隐藏 `.part.gif` 候选。
- GIF 转换阶段显示目标体积；无法达到目标时仍保留有效 GIF，并在完成状态明确说明。
- 实况合成失败继续保留原始图片和动态视频，单组失败不阻断后续组合。

### 修复

- 修复顶层切页手势与历史记录卡片左滑手势竞争的问题。
- 修复横向切换页面后队列、历史和设置滚动位置丢失的问题。
- 修复多个历史卡片操作区可能同时保持展开的问题。
- 修复 GIF 压缩开关和目标大小未写入待恢复任务及历史记录，导致重启/重新下载后配置丢失的问题。
- 修复重新下载 GIF 历史任务时格式可能回落到 MP4 的问题。
- 修复来源本身为 GIF 时，下载已成功但 `YdlEngine.findResultFile()` 未把 `.gif` 识别为媒体结果的问题。
- 修复发布首轮 Lint 发现的最低系统兼容问题：新 GIF 子进程清理调用 API 26 的 `Process.isAlive()`/`destroyForcibly()`，与 `minSdk 24` 冲突；现恢复使用 API 24 可用的 `Process.destroy()`。

### 内部更改

- `DownloadTask` 新增 `gifCompressionEnabled`、`gifTargetBytes`；`PendingTasks` 与 `HistoryDb` 同步持久化，旧记录默认关闭压缩并使用 10 MB 目标。
- `GifCompression` 集中管理目标字节换算、压缩档选择、最多两次尝试和输出区间估算。
- `DouyinGallery`、`XiaohongshuMedia` 增加实况合成进度回调，`QueueManager` 统一转换为 `PROCESSING` 状态和阶段文案。
- Android 版本更新为 `versionName = 1.6.0`、`versionCode = 9`，签名交付文件名更新为 `SuDownloader-v1.6.0.apk`。
- 同次仓库更新还独立完善 Windows 深色/浅色/跟随系统主题，但 Windows 与 Android 仍不共享运行时代码；`experiments/douyin-hd-test/` 未修改。

### 发布验证

- 首轮执行 `clean testDebugUnitTest lintDebug lintRelease assembleRelease`：单元测试及 Release 打包完成，但 Debug/Release Lint 报告 GIF 子进程清理包含 2 个 `NewApi` 错误；完成 API 24 兼容修复后从 `clean` 重新完整验证。
- 最终干净验证：`BUILD SUCCESSFUL in 1m 43s`，86 个任务中 84 个执行、2 个为最新状态。
- `testDebugUnitTest`：61 项测试，0 失败、0 错误、0 跳过，共 10 个测试套件。
- `lintDebug` 与 `lintRelease`：均通过；每个变体 0 错误、25 个非阻断警告、1 个提示。
- Kotlin Debug/Release 编译、R8、资源优化、签名与 APK 打包均通过。
- 已知非阻断构建提示：AGP 旧 Variant API/旧 Kotlin 集成配置后续将弃用；部分内置原生库无法剥离调试符号。
- APK：`SuDownloader-v1.6.0.apk`，55,760,414 字节（53.18 MiB）。
- 包信息：`com.su.downloader`，`versionCode = 9`，`versionName = 1.6.0`，`minSdk = 24`，`targetSdk = 36`，仅包含 `arm64-v8a`。
- 签名：APK Signature Scheme v2 校验通过，签名者 1 个；证书 SHA-256 为 `6A413C7603A00999CCF059D0CCB2DE0A910D12AAF0A5B5EBE44CB67C0AFE22A5`。
- APK SHA-256：`832524FF96E80234ABACB17ADB7E8A31CC6A3952D2AC222AC0EDC25CFDEC4473`。
- GitHub Release：已发布 `SuDownloader-v1.6.0.apk`；远端资产状态为 `uploaded`，大小 55,760,414 字节，远端 digest 与本地 SHA-256 一致。
- 待真机回归：Pager 页面手势及状态保留、历史页下拉搜索和互斥左滑、不同长度 GIF 的压缩效果、多组实况合成阶段进度。

追溯：发布提交 `c2e7cab2bad049cfc823459ed2954ca028036df0`；标签 `v1.6.0`。完整说明见 `docs/releases/v1.6.0.md`。

## 1.5.0（2026-08-27）

### 新增

- 新增小红书专用图文下载后端，识别 `xiaohongshu.com`、`xhslink.com` 和 `xhslink.cn` 链接。
- 支持小红书单张图片、多张图片、纯实况图以及静态图与实况图混合图集。
- 支持分别选择静态图片、动态视频或智能实况；智能模式在 vivo/iQOO 设备生成相册兼容的图片与视频组合，在其他兼容设备生成标准 Motion Photo。
- 小红书普通视频笔记继续交由 yt-dlp，保留现有画质、编码和格式选择能力。
- 新增小红书 Cookie 登录入口及解析失败提示；无需登录即可访问的作品仍可直接解析。
- 新增统一代理分流策略，覆盖 yt-dlp 解析与下载、抖音/X/小红书直连资源、Coil 在线封面、登录 WebView 和 yt-dlp 在线更新。
- 新增代理地址格式和端口校验；支持 HTTP、HTTPS、SOCKS、SOCKS4 与 SOCKS5。
- 新增媒体缩略图文字标记：`图片`、`图集`、`实况图`、`多视频`、`混合`、`GIF`。

### 修复

- 修复小红书实况照片静态封面和部分普通图集图片保存后带中央“小红书”水印的问题。
- 根据图片 `traceId` 构造多个原图 CDN 候选，并支持 `spectrum/…` 类型标识。
- 修复 `notes_pre_post/…` 类型图片在重构无水印地址时丢失路径前缀、导致普通图集和实况封面下载返回 HTTP 404 的问题。
- 修复 `notes_uhdr/…` 与 `note_pre_post_uhdr/…` 类型原图在重构地址时丢失命名空间、导致实况仅保存 MP4 或整部作品下载失败的问题。
- 增加网页图片地址去除水印处理模板后的下载兜底，保留平台返回的完整签名目录，兼容无法通过 `traceId` 重构的图片。
- 补充识别 `original`、`origin_img`、`url_multi_level`、`url_size_large` 等小红书原图字段，并优先使用平台返回的有效原图/大图地址，减少无效 CDN 轮询和 HTTP 404。
- 小红书单个资源失败时会刷新作品页获取新地址并重试一次；重试后仍失败时继续下载图集中的其他资源，不再让整组已可用内容全部失败。
- 小红书图集资源改为最多 3 路并行下载，并清理失败下载留下的 `.part` 临时文件；部分成功时在任务结果中显示失败资源数量。
- 修复部分小红书图集解析成功后没有任务封面的问题；封面展示与无水印原图下载改用独立候选地址。
- 小红书任务卡封面恢复为优先显示无水印原图，网页预览图仅在原图地址不可用时兜底。
- 修复任务卡直接加载大尺寸原图或 HEIC 后封面空白的问题；改为加载同源无水印 CDN 生成的 720px JPEG 缩略图。
- 修复 vivo 实况方向处理误重编码真正 JPEG 封面的问题；真正 JPEG 仍按原始字节保留。对于被小红书错误标记并保存为 `.jpg` 的 HEIC，现按文件头识别并转换成 vivo 可配对的真正 JPEG，同时迁移主要拍摄参数。
- vivo 实况方向判断增加图片/视频实际显示比例和中间关键帧内容比对，可区分 0°/180° 与顺/逆 90°；视频在必要时居中裁切到照片比例，并归一为原生相机常见的“横向编码 + Display Matrix”布局。
- 修复部分设备返回硬件位图时关键帧像素读取失败、导致抖音和小红书实况统一回退为原图与 `_live.mp4` 的问题；关键帧比对失败时现安全回退到尺寸/方向元数据，HEIC 解码失败时回退系统 `BitmapFactory`，不再中断实况合成。
- 排除带 `WM`、`wlteh`、`watermark` 等水印特征的网页展示图；无水印原图不可用时不再静默回退到带水印版本。
- 修复开启代理后国内站点页面、图片或视频 CDN 也被强制代理的问题；已识别的国内站点和 `.cn` 域名默认直连。
- 修复代理配置无效时部分网络请求静默回退直连的问题，降低代理绕过风险。
- 修复 yt-dlp 在线更新未使用应用代理且失败原因不明确的问题。
- 修复队列与历史记录中多媒体标签信息过于简略，无法区分图集、实况、多视频和混合内容的问题。
- 修复抖音实况合成失败日志缺少 Android `Log` 引用和模块标签、导致 Debug/Release Kotlin 编译失败的问题。

### 界面与交互调整

- 底部导航改为覆盖在页面底部显示，不再由 `Scaffold` 为导航条额外保留整块页面高度。
- 下载页新增任务按钮上移，避免与底部导航重叠。
- 缩小下载任务卡片的纵向内边距、元素间距和底部操作按钮高度，使卡片更紧凑。
- 新建任务输入从“视频链接”调整为“作品链接”，提示图片、实况和视频均可解析。
- 设置页代理说明改为“国内站点直连，其他站点使用代理”，并显示代理输入错误提示。
- 设置页将“yt-dlp 版本”简化为“版本”，在线更新失败时显示具体错误。
- 小红书内置登录单独使用电脑端 Chrome UA、宽视口和页面缩放，并从桌面版作品页进入；其他站点继续使用移动端模式。

### 内部更改

- 新增 `DownloadBackend.XIAOHONGSHU_MEDIA`，接入队列进度、取消、恢复、清理和历史记录链路。
- 抖音与 X 的直接网络请求改用统一的 `ProxyPolicy`，移除各自重复的代理解析代码。
- Application 持续监听代理设置，使 WebView 与在线封面加载无需重启即可应用新分流规则。
- 引入 AndroidX WebKit 以支持应用内登录 WebView 的代理覆盖与国内域名绕过。
- 增加代理策略和 yt-dlp 请求参数相关的本地测试代码。
- Android 版本更新为 `versionName = 1.5.0`、`versionCode = 8`，签名交付文件名更新为 `SuDownloader-v1.5.0.apk`。

### 发布验证

- 首轮验证发现 `DouyinGallery` 的实况合成失败日志缺少 `Log` 导入和 `TAG`，导致 Debug/Release Kotlin 编译失败；完成最小修复后重新执行全部发布验证。
- `testDebugUnitTest`：57 项测试，0 失败、0 错误、0 跳过。
- `lintDebug` 与 `lintRelease`：均通过并生成 HTML/SARIF 报告；每个变体报告 25 项非阻断提示、0 个阻断错误。
- 干净构建命令：`clean testDebugUnitTest lintDebug lintRelease assembleRelease`；通过 Kotlin 编译、R8、资源优化和签名打包，最终结果为 `BUILD SUCCESSFUL`。
- APK：`SuDownloader-v1.5.0.apk`，55,723,326 字节（53.14 MiB）。
- 包信息：`com.su.downloader`，`versionCode = 8`，`versionName = 1.5.0`，`minSdk = 24`，`targetSdk = 36`，仅包含 `arm64-v8a`。
- 签名：APK Signature Scheme v2 校验通过，签名者数量为 1；证书 SHA-256 为 `6A413C7603A00999CCF059D0CCB2DE0A910D12AAF0A5B5EBE44CB67C0AFE22A5`。
- APK SHA-256：`FDF1E0440CEF26C9C2D8CD36D711C02FD5AC5750202AD0BBE2DA3E7823EE2976`。
- GitHub Release：已发布 `SuDownloader-v1.5.0.apk` 资产；远端大小与 SHA-256 均和本地签名交付物一致。
- 已在 vivo V2408A 真机定位实况仅保存 MP4 的原因：`notes_uhdr` 与 `note_pre_post_uhdr` 原图命名空间被丢失；补全后的原图 CDN 地址已验证返回 `HTTP 200 image/jpeg`。
- 用户已确认修复后小红书实况下载测试成功，静态图与动态视频能够正常取得，不再只留下 `_live.mp4`。
- 真机下载目录已确认普通图集、多图图集及多组实况图片/视频可以写入公共 `Download/Su Downloader/小红书` 目录。
- 待继续验证：任务卡无水印封面、带 EXIF 旋转的实况动态方向、小红书电脑端 WebView 登录与 Cookie 保存、静态/动态内容单独选择、国内直连、海外代理、在线封面及 yt-dlp 在线更新。

追溯：发布提交 `915e8ffb1a2d81a7db591174938d9b4c99af6c26`；标签 `v1.5.0`。

## 1.4.0（2026-08-26）

### 新增

- 新增 X/Twitter 多图片、多视频及图文混合解析与集合下载，图片使用原图下载路径，视频继续复用 yt-dlp。
- 新增通用循环动图识别；X 等平台以 MP4 提供的循环动图可使用内置 FFmpeg 转换为标准 GIF。
- 抖音实况图新增标准单文件 Motion Photo 合成；vivo/iQOO 设备可生成相册兼容的同名 JPG + MP4 配对文件。
- 下载后端与媒体展示类型分离，正式加入 `YTDLP`、`DOUYIN_GALLERY`、`TWITTER_MEDIA` 三种后端路由。

### 完善

- 队列、待恢复任务、历史记录和 Compose 界面同步支持 GIF、多视频、混合媒体、后端类型及图片/视频数量。
- 实况照片合成失败时保留原始图片和动态视频，并记录回退结果，避免把未完成的合成显示为成功。
- 发布版本更新为 `versionName = 1.4.0`、`versionCode = 7`。

### 已记录验证

- 50 项 Android 本地单元测试和 `lintDebug` 已重新执行，记录结果为 `BUILD SUCCESSFUL`。
- 签名 Release 构建、R8、资源优化和 Release Lint 已通过。
- 已验证发布 APK 仅包含 `arm64-v8a`，APK Signature Scheme v2 校验通过。

追溯：功能提交 `6f623ce6b5999588384b84b491cf5feaccc3f7c3`；发布提交及标签 `e81f51e4bffe846bb9769cc5cd0d064883a9f39d`（`v1.4.0`）。

## 1.3.0（2026-08-25）

### 新增

- 新增 Android 抖音图集专用解析与下载后端，支持普通图集、GIF、实况图和静态/动态混合图集。
- 图集任务支持下载全部内容、仅原图或仅动态视频，并按作品建立独立结果目录。
- 新建任务、队列和历史记录增加媒体类型、图片数量及结果目录展示。

### 完善

- 多资源任务接入既有队列、进度、暂停/取消、前台通知、待完成任务恢复和历史记录链路。
- 同一功能提交同步增强了 Windows 抖音图集/视频分流和网页高清解析的取消能力；两个平台仍保持独立实现。
- 发布版本更新为 `versionName = 1.3.0`、`versionCode = 6`。

追溯：功能提交 `22168df7cf07e712e9fcad079a9ae69e7b763d19`；发布提交及标签 `d38d4e569629489c014444baeb80c421ace4e39d`（`v1.3.0`）。

## 1.2.1（2026-08-25）

### 新增与优化

- 链接提取优先识别 `xiaohongshu.com` 和 `xhslink.com`，并将下载目录映射为“小红书”；本版本尚未包含后续的小红书专用图文下载后端。
- 抖音 WebView 登录从已加载首页发起到创作服务平台的站内跳转，并自动尝试保存 Cookie；超时后保留页面并提供手动指引。
- 将“解析”和“解析并自动下载”意图固化到单次解析 Attempt，旧解析被替换时同步失效，降低自动下载状态串扰。
- 增加小红书目录映射、链接提取和 yt-dlp 请求相关测试。

追溯：发布提交 `00b966e4e3d36de708c21cd776ebc25ccd364064`。Git 中没有可确认的 `v1.2.1` 标签。

## 1.2.0（2026-08-24）

### 构建与体积

- Release 构建只保留 `arm64-v8a` ABI，移除其他架构原生负载。
- 启用 R8 代码压缩和资源收缩，并为应用入口、youtubedl-android、FFmpeg 与 Commons Compress 补充保留规则。
- 已记录完成单元测试、Lint、R8 打包、签名和单 ABI 检查。

### 稳定性

- 优化 yt-dlp 解析请求和前台解析通知流程。
- 前台服务增加解析活动处理，使解析与下载期间的后台生命周期更稳定。
- 发布版本更新为 `versionName = 1.2.0`、`versionCode = 4`。

追溯：发布提交及标签 `3bab2b0d5254f7e4df9589414114de93c6384331`（`v1.2.0`）。

## 1.1.1（2026-08-24）

- 优化主界面滑动导航和页面切换体验。
- 调整历史记录、设置页面和相关 Compose 界面。
- 发布版本更新为 `versionName = 1.1.1`、`versionCode = 3`。

追溯：发布提交及标签 `833200ecdc8b5c6dddf91ce49b8142534901f0af`（`v1.1.1`）。

## 1.1.0（2026-08-23）

### 稳定性

- 修复解析通知与后台下载稳定性，扩展前台服务对解析和下载活动的管理。
- 完善 Cookie 保存、yt-dlp 请求及相关错误处理，并补充 Cookie、下载服务和请求测试。

### 界面

- 调整新建任务、下载队列和设置页面的交互及展示。
- 发布版本更新为 `versionName = 1.1.0`、`versionCode = 2`。

追溯：稳定性提交 `5366b9c1cf956f266d56ea50d59ce6c1ff4fb1d1`；发布提交及标签 `1c494f9d384a8c7fef3133165cfc7a612b32e54a`（`v1.1.0`）。

## 1.0（2026-08-23）

- 增强 Android 链接解析、Cookie 处理和内置登录稳定性。
- 完善 yt-dlp 请求构建、新建任务解析流程及错误反馈。
- 增加 CookieStore 和 YdlEngine 请求相关测试。

追溯：提交及标签 `c40493762479db8f872f930ffd49e97e71c274c6`（`v1.0`）。

## 历史边界

- Git 可追溯历史始于 2026-08-22；`v1.0` 之前的初版开发由多个提交逐步形成，不在本文件中虚构为未存在的正式版本。
- `android/dist/`、工具链与签名材料被 Git 忽略，旧 APK 的生成时间、精确构建环境和每次覆盖过程不能只根据提交历史还原。

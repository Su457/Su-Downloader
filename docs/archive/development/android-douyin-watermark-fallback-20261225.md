# Android 抖音回退水印修复、解析偏好迁移与模拟器排障记录

记录日期：2026-12-25（Asia/Shanghai）。本轮针对 Android Studio 调试版 `com.su.downloader.debug`，不涉及 Windows 客户端。源码修改前的提交基线为 `d38683e`；工作区另有其他未提交改动，本次仅提交下文列出的相关补丁。

## 反馈与调查范围

用户先反馈 Android Studio 测试时卡顿，右侧整个模拟手机有时关闭或消失。在处理模拟器环境后，用户反馈体验“好多了”，随后发现最近一次抖音下载出现平台水印。用户进一步确认：快速解析没有水印，登录抖音账号后高清解析也没有水印，因此需要核对各解析路径的差异。

本轮调查读取了测试版下载历史、脱敏后的解析日志、同一作品移动分享页的元数据，以及用户已下载文件的本地抽帧。没有把真实 Cookie、播放签名、分享链接、作品 ID、完整文案或私人媒体写入仓库。视频检查插件在上传本地文件时失败，画面证据改由本机 FFmpeg 抽帧取得。

## 水印问题的证据

### 实际解析路径

最近一条带水印记录的下载后端为 `DOUYIN_WEB`，媒体类型为 `VIDEO`，`douyin_fast_result = true`。这个标记也用于高清失败后的移动回退结果，不能只凭它认定用户主动选择了“极速优先”。

同次解析的 `DouyinTiming` 显示：

- 总耗时约 28,215 ms，最终 `route=mobile`。
- 桌面尝试约 26,645 ms，经过一次静默验证空壳重载，最后以 `noTargetAfterReload` 早退。
- 移动 WebView 约 1,557 ms，成功从 `source=router` 提取目标作品数据。
- 同一作品的移动分享页元数据包含 `/aweme/v1/playwm/` 播放地址，查询参数带有 `ratio=720p`。

本地下载文件为 1280×720、60 fps、1,457,801 字节，时长约 11.492 秒。第 1 秒和第 6 秒抽帧可见位置变化的抖音角标，第 10 秒可见抖音片尾；作品元数据中的原始时长约 8.534 秒。文件证据与水印播放版本的表现相符。

### 快速解析和登录后的差异

| 路径 | 修复前地址处理 | 现场证据与解释 |
| --- | --- | --- |
| 极速优先的 HTTP 分享页解析 | `parseMobileShareHtml()` 对视频地址调用 `normalizeNoWatermarkUrl()`，将 `/playwm/` 改为 `/play/` 后去重 | 现场存在 `route=fastHttp`、总耗时约 650 ms 的成功记录；该分支已有无水印地址处理 |
| 高清优先的桌面 WebView | `playerDataScript()` 提取候选，`parsePayload()` 通过 `parseFormats()` 接收地址，原先没有统一转换 | 用户登录后，最新日志变为 `route=desktop`、`source=player`，总耗时约 20,510 ms；用户反馈该次无水印 |
| 高清失败后的移动 WebView | 复用同一套 `playerDataScript()` → `parsePayload()`，直接保留分享页返回的 `playwm` 地址 | 与带水印下载的 `route=mobile` 记录吻合，属于确定的处理遗漏 |

登录改变了该次解析能否成功使用桌面播放器的条件，绕开了移动回退中的遗漏。不能将登录理解为统一的“去水印开关”，也不能认为分享页天然只能返回带水印结果。关键差异是 HTTP 与 WebView 两条实现没有采用一致的视频地址处理。

极速优先若在 HTTP 阶段失败，后续仍可能进入网页及移动回退，因此只修复某个模式或依靠登录不足以覆盖问题。

## 源码修复与边界

修改位置：[DouyinWebResolver.kt](../../../android/app/src/main/java/com/su/downloader/engine/DouyinWebResolver.kt)。

在 `parsePayload()` 校验作品身份并完成图集分流之后，对所有视频格式逐项执行：

1. 使用与 HTTP 分享页相同的 `normalizeNoWatermarkUrl()` 处理每个候选地址。
2. 对处理后的候选去重，保留原有顺序。
3. 将处理后的格式放入 `ResolvedMedia.videos`，再进入缓存、预览和下载流程。

这样，桌面 WebView 和移动 WebView 回退都会与现有 HTTP 极速解析使用同一地址规则。下载阶段复用匹配缓存时，取得的候选也已完成处理；`writeInfoJson()` 从候选列表取出的首个下载地址随之得到修正。

范围与兼容性：

- 只规范化视频候选；音频候选继续保留原地址。
- 原本无需转换的 CDN 地址及其查询参数保持原样；测试使用虚构签名参数验证其不被改写。
- 不改变桌面优先顺序、超时、取消、目标作品 ID 校验、高清缓存优先级或图集专用路径。
- 不改变持久化格式、应用身份或平台通道。
- 这是播放地址选择修复，不进行像素层面的水印擦除，也不承诺处理作者已嵌入源画面的标记。
- 已下载文件不自动重写或删除；需要重新解析、下载以取得新的文件。进程内解析缓存随此次调试版更新和重启重新建立。

## “抖音视频解析”设置入口迁移

修改位置：[settings_page.dart](../../../flutter_ui/lib/pages/settings_page.dart)。

将完整的 `douyinParseMode` 设置项从“引擎与高级”移动到“下载偏好”，放在“默认格式”之后、“同时下载数量”之前。新路径为：

**设置 → 下载偏好 → 抖音视频解析**

仍提供“高清优先”和“极速优先（720p）”。保留原键 `douyinParseMode`、取值 `hd` / `fast`、默认值及原生保存接口，已有偏好无需数据迁移。原“引擎与高级”保留 yt-dlp 版本、自动更新和高级参数。

设置搜索根据 `settingGroups` 生成目标分组，入口随分组迁移；本轮没有改写独立搜索协议。Android README 同步更新了使用路径。

这一归类将决定下载前行为的站点解析策略与清晰度、格式等偏好放在一起，用户不必为切换日常解析模式进入引擎维护页。

## 回归测试、构建与交付

### 新增和调整的用例

[DouyinWebResolverTest.kt](../../../android/app/src/test/java/com/su/downloader/engine/DouyinWebResolverTest.kt) 新增两项回归：

1. 模拟桌面解析失败后进入移动 WebView，输入同时包含水印地址、等价无水印地址、重复项和带虚构签名参数的普通 CDN 地址。检查地址转换、去重顺序、普通查询参数保留、音频原样保留，并确认写入及读取缓存后视频候选仍正确。
2. 直接检查桌面 WebView payload 中的水印视频地址也会经过同一转换，避免只补移动回退而遗漏共享入口。

新增用例在修复生产代码之前均因地址仍带 `playwm` 而失败。修复后回归通过。测试实现期间曾尝试直接验证 `writeInfoJson()`，但本地 JVM 的 `android.net.Uri.parse()` 是未模拟的 Android 桩；最终用例验证到下载实际复用的候选及缓存边界，没有为此添加测试依赖或改变生产序列化行为。下载 JSON 选择候选首地址的关系另经源码核对，不能把该项写成已执行的完整序列化集成测试。

[login_and_parse_test.dart](../../../flutter_ui/test/login_and_parse_test.dart) 更新原设置用例：从“下载偏好”进入，选择“极速优先（720p）”，确认仍提交 `douyinParseMode=fast`；返回“引擎与高级”后确认旧入口消失、yt-dlp 更新入口仍存在。

### 最终验证结果

| 验证 | 本轮实际结果 |
| --- | --- |
| `:app:testDebugUnitTest --tests '*DouyinWebResolverTest*'` | 45 项，0 失败、0 错误、0 跳过 |
| `flutter test --no-pub test/login_and_parse_test.dart test/feedback_test.dart --reporter compact --concurrency=2` | 23 项通过 |
| `node --test android/app/src/test/js/DouyinWebResolver.test.cjs` | 28 项通过 |
| `flutter analyze --no-pub lib/pages/settings_page.dart test/login_and_parse_test.dart` | 无问题 |
| `:app:assembleDebug` | 构建成功 |
| `git diff --check` | 检查通过；另有工作区原有文件的换行提示 |

合计 96 项相关自动化测试通过。Gradle 通过 `android/gradle/flutter-repositories.init.gradle` 配置仓库，限制为 2 个 worker，并复用 Android Studio 当时的 Gradle 用户目录。验证在当时工作区执行，其中包含其他尚未提交的界面改动；本次提交仅纳入本轮相关补丁，没有对纯提交树另做隔离重建。

调试包输出为 `android/app/build/outputs/apk/debug/app-debug.apk`，使用 `adb install -r -t` 覆盖更新到当前 Pixel 8 模拟器，返回 `Success`；随后 `MainActivity` 冷启动返回 `Status: ok`。覆盖安装没有清除应用数据，更新后下载历史仍可读取。没有额外导出或检查真实 Cookie，账号业务状态由用户后续测试确认。

已打开更新后的应用及设置首页。用户明确表示自行测试后停止继续操作模拟器，因此这里不宣称完成了新入口的全部设备端交互、未登录实站点下载或修复后视频内容验收。自动化设置用例已覆盖新入口与保存接口。

本轮没有运行全量 Android/Flutter 测试、Lint、Release 签名包构建、真机测试或 GitHub 发布。现存构建弃用提示未纳入此修复。

## 同轮模拟器卡顿与退出排查

这一部分属于本机开发环境记录，未修改仓库内工具链配置。

### 退出与资源证据

- 用户确认“消失”指整个模拟手机关闭，而非仅 Su Downloader Activity 退出。
- Android Studio 日志在当天 11:37、11:41、20:26、20:35 附近记录模拟器异常退出；Windows 应用事件也指向 `qemu-system-x86_64.exe`，异常码为 `0xC0000005`。该异常只能证明模拟器宿主进程崩溃，不能单凭它确定底层模块。
- 初次采样约 32 GB 内存只剩约 4 GB 可用，模拟器约占 5.9 GB；存在两组 Gradle/Kotlin 编译进程，分别使用项目便携 Gradle 用户目录和用户默认 `.gradle` 目录，合计约 6 GB。
- 经 `--status` 确认项目目录中的旧 Gradle daemon 为 `IDLE` 后，按用户要求用 `--stop` 正常停止。其 Kotlin 编译器也退出，保留 Android Studio 的另一组。两套 Gradle 用户目录未在本轮统一。
- 关闭旧组后模拟器仍然再次崩溃；当次崩溃后采样约有 15 GB 可用内存、CPU 约 10%。这是崩溃后的资源快照，不能作为崩溃瞬间内存状态，但足以说明释放旧编译组没有解决复发。

### 图形模式对比与保留配置

Pixel 8 AVD 为 API 36、x86_64、4 核、4096 MB RAM、1080×2400，原图形模式为 `hw.gpu.mode=swiftshader`。WHPX 检查显示可用。

先备份 AVD 配置，再试 `auto`。该次启动日志先报告主机 Vulkan 函数加载失败，随后选择 Lavapipe/SwiftShader 软件路径，因此自动模式没有实际使用硬件图形渲染。

随后将该 AVD 改为 `hw.gpu.mode=host`，以独立窗口启动。日志确认 GLES 使用 NVIDIA GeForce RTX 4060 Laptop GPU，Vulkan 设备选择也识别为 RTX 4060；模拟器完成启动、应用启动成功，短时观察没有复现退出，用户随后反馈“好多了”。保留 `host` 配置及原配置备份。

这些结果支持在这台电脑继续采用硬件图形模式测试，但没有足够证据断言所有 `0xC0000005` 都由 SwiftShader 引发，也没有长期稳定性或同条件性能基准。相关 AVD 文件位于用户目录，未纳入 Git。

另发现后台 ADB 来自手机助手，版本为 34.0.3，而项目 SDK 中为 37.0.1。现场没有证实它导致模拟器崩溃，本轮未替换 ADB 服务或修改手机助手。

独立窗口的后续使用方法：在 Android Studio 的 Settings → Tools → Emulator 取消勾选 `Launch in the Running Devices tool window`，再从 Device Manager 启动 Pixel 8。窗口模式和硬件图形模式是两项独立设置，不能仅凭独立窗口就认定已启用 GPU。

## 后续自测范围

用户自行验证以下场景即可针对本次修复形成实站点证据：

- 高清优先成功，下载对应的正常播放器视频。
- 高清失败后自动走移动回退，结果不再因 `playwm` 地址遗漏而带平台角标或额外片尾。
- 极速优先正常解析、以及 HTTP 失败后进入网页回退。
- “下载偏好”中的解析模式切换、重启后保留、设置搜索定位。
- 对原先带水印的条目重新解析和下载，旧文件的保留、重命名或覆盖继续遵循用户已有的文件冲突偏好。

无需为验证此问题主动清除登录凭据、下载历史或已保存文件。此处仅列验收范围，不表示这些用户自测已经完成。

# Windows 开发记录（归档）

> 本文保留截至 2026-12-22 的实现和验证快照。Windows 客户端于 2027-01-01 移出主分支。以下路径和命令以 [`windows-legacy` 快照](https://github.com/Su457/Su-Downloader/tree/windows-legacy) 为准，参见[源码与运行指南](https://github.com/Su457/Su-Downloader/tree/windows-legacy/windows)和[归档架构说明](https://github.com/Su457/Su-Downloader/blob/windows-legacy/docs/架构说明.md#windows)。

## 记录基线

- 2026-12-22 更新。以当前源码和提交历史至 `ee86937` 为依据；Windows 最新代码提交为 2026-10-25 的 `99fbe8c`，此后提交集中于 Android/Flutter。
- 结论来自 Git 历史、Windows 源码、`requirements.txt`、README 和默认配置定义。
- 用户本地的 `config/config.json`、`database/history.db`、Cookie、下载文件与日志均被 Git 忽略；本文只记录其机制和路径，不读取或记录用户数据。
- 2026-08-30 同次仓库更新新增 Windows 跟随系统/深色/浅色主题、全局主题令牌和 Windows 11 DWM 背景；该改动与 Android `v1.6.0` 独立，不改变 Windows 下载核心、队列或历史数据格式。提交为 `9c634b15429719256504a0607cdc59dc40ccd8fe`。

## Python 环境与依赖

- 支持环境：Windows 10/11，Python 3.10 或更高版本。
- 当前仓库根目录的 `.venv/pyvenv.cfg` 显示本地虚拟环境使用 Python 3.12.6；`.venv/` 被 Git 忽略，不属于可复现的仓库内容。
- Python 依赖：`PySide6>=6.7.0,<7.0.0`、`yt-dlp[default]==2026.8.19`、`playwright==1.62.0`。
- FFmpeg 是外部程序，要求 `ffmpeg`、`ffprobe` 可从 `PATH` 访问，或通过设置指定目录。
- 抖音网页高清解析由 Playwright 驱动本机已安装的 Chrome 或 Edge；项目不随包分发浏览器。
- YouTube JavaScript Challenge 运行时按 Deno、Node.js、QuickJS 顺序自动探测；README 建议 Node.js 22+ 或 Deno 2.3+。

本地运行方式：

```powershell
cd windows
python -m venv .venv
.venv\Scripts\Activate.ps1
python -m pip install -r requirements.txt
python main.py
```

当前项目没有已确认的 EXE、安装器或自动更新实现。

## 项目结构

```text
windows/
├── main.py                  # QApplication 入口、日志与全局异常处理
├── requirements.txt         # PySide6、yt-dlp 与 Playwright 依赖
├── config/
│   ├── settings.py          # 默认配置、线程安全读写与路径解析
│   └── config.json          # 用户配置；运行时生成，Git 忽略
├── core/
│   ├── app_log.py           # 日志初始化与轮转
│   ├── downloader.py        # yt-dlp 下载工作线程
│   ├── douyin_resolver.py   # 抖音网页播放器高清候选解析
│   ├── formatter.py         # yt-dlp 参数、格式、站点目录和路径处理
│   ├── gallery.py           # 抖音图集、GIF、实况图解析与下载
│   ├── models.py            # 下载任务与状态模型
│   ├── parser.py            # 链接提取、平台入口分流和媒体信息解析
│   └── queue_manager.py     # 并发队列、任务控制、恢复与持久化
├── database/
│   ├── database.py          # SQLite 历史记录访问层
│   ├── history.db           # 运行时数据库；Git 忽略
│   └── pending_tasks.json   # 退出时未完成任务；Git 忽略
├── ui/
│   ├── components.py        # 通用组件和任务卡片
│   ├── download_page.py     # 链接解析、新建任务与下载页
│   ├── history_page.py      # 历史搜索、删除与重新下载
│   ├── main_window.py       # 主窗口、服务装配、托盘与关闭流程
│   ├── settings_page.py     # 设置界面与主题模式选择
│   ├── styles.py            # 深/浅主题令牌、全局 QSS 和 QPalette
│   └── theme.py             # 模式归一化、系统配色检测与 Windows DWM 背景
├── downloads/               # 默认下载目录；内容被 Git 忽略
└── logs/                    # 运行日志；Git 忽略
```

## 下载核心与 yt-dlp 调用

- `VideoParser.parse()` 对抖音视频优先调用 `DouyinResolver`，从桌面网页播放器取得分离的视频/音频候选；解析失败时回退到原有 yt-dlp 流程。其他媒体仍使用 `yt_dlp.YoutubeDL(options).extract_info(url, download=False)`。
- `DouyinResolver` 使用 Playwright 读取播放器数据，按目标分辨率和同分辨率最高帧率选择候选，并通过 FFprobe 探测可用的 CDN 地址；结果被转换为 yt-dlp 可消费的透明信息字典。
- 提交 `b2bd7f1117068e762e3eaf58fd9b373a3b98bee2` 补充了播放器音频字段兼容：除 `playAddr` 外，也识别音频条目的 `urlList`、`playApi`，并兼容 `size` 文件大小字段。
- `VideoParser`、`DouyinResolver` 与 FFprobe 探测共享取消事件；取消时停止等待网页播放器数据，终止正在运行的 FFprobe 子进程，并以专用取消状态返回 UI，而不是显示为普通解析失败。
- `DownloadWorker.run()` 对网页高清解析结果调用 `YoutubeDL.process_ie_result(..., download=True)`，复用原有 yt-dlp 下载、进度回调和 FFmpeg 合并能力；普通任务继续使用 `extract_info(url, download=True)`。
- 从 `pending_tasks.json` 恢复的抖音高清任务不持久化完整媒体地址，下载时会重新解析；重新解析失败则回退 yt-dlp。
- `build_ydl_options()` 统一生成输出模板、临时目录、画质、容器、音频提取、字幕、重试、覆盖策略、限速、代理、Cookie、FFmpeg 路径和高级参数。
- 视频支持 MP4、MKV、WEBM 合并目标；音频路径使用 yt-dlp 的 `FFmpegExtractAudio` 后处理器，字幕嵌入使用 `FFmpegEmbedSubtitle`。
- `DownloadWorker` 运行在 Qt 工作线程中，通过 Signal 上报状态、进度、完成、取消和错误。

## 平台识别逻辑与支持范围

平台处理分成三层：

1. `extract_media_url()` 从纯链接或分享文本中提取 URL，并优先选择已知媒体域名。
2. `VideoParser` 对抖音图集做专用分流，对抖音视频优先使用网页高清解析器，其余链接交给 yt-dlp 提取器；抖音高清解析失败时也回退 yt-dlp。
3. yt-dlp 返回的 `extractor_key`/`extractor` 写入 `site`，`site_directory()` 再映射为自动分类目录。

源码中可明确确认的优先识别域名包括：YouTube/YouTu.be、Bilibili/b23.tv、抖音、TikTok、Twitter/X、Instagram。自动分类映射还包含 Facebook、Reddit、Vimeo；未命中的站点进入 `Other`。

支持范围应按以下边界理解：

- 上述名单是项目自有的链接优先识别和目录分类名单，不是完整的下载站点白名单。
- 任意合法 HTTP(S) URL 都可继续交给 yt-dlp；能否解析和下载取决于当前安装的 yt-dlp 提取器、站点状态、Cookie 和网络环境。
- 抖音图集不依赖 yt-dlp，使用 `gallery.py` 的专用解析器；抖音视频由 `douyin_resolver.py` 优先解析网页高清流，再交给 yt-dlp 下载和 FFmpeg 合并，失败时使用原 yt-dlp 提取路径。
- 抖音视频画质选项包含 4K、2K、1080p、720p、540p；实际可用画质和帧率取决于网页播放器返回的候选。
- 提交 `79a6ca341d652f06851783a597f3392dee75f07d` 已确认增强实况图“原图 + 动态 MP4”和 GIF/动图保存逻辑。

## 下载队列与流程

```text
粘贴链接/分享文本
  → DownloadPage 调用解析线程
      ├─ 清空输入/关闭程序 → 设置取消事件并停止解析
      └─ 解析完成信号到达前再次检查输入与取消状态，避免旧结果回填
  → VideoParser 提取并归一化媒体信息
      ├─ 抖音图集 → gallery.py
      ├─ 抖音视频 → DouyinResolver（失败回退 yt-dlp）
      └─ 其他媒体 → yt-dlp
  → 用户选择类型、画质、格式、字幕、目录与冲突策略
  → 创建 DownloadTask
  → QueueManager.add_task()
  → 并发槽位可用时创建 QThread，并按任务类型分发
      ├─ 图集 → GalleryDownloadWorker → 保存图集目录，直接进入结果处理
      └─ 其他任务 → DownloadWorker
          → build_ydl_options()
          → 网页高清源：yt_dlp.YoutubeDL.process_ie_result(download=True)
            普通/回退源：yt_dlp.YoutubeDL.extract_info(download=True)
          → FFmpeg 后处理（按任务需要）
  → 更新 SQLite 历史与 UI/系统通知
```

- 默认并发数为 2，可配置；队列支持暂停、继续、取消、重试、删除和清理已结束任务。
- `persist_pending()` 把运行状态任务保存为 `database/pending_tasks.json`；`MainWindow` 初始化时调用 `restore_pending()` 重新入队，并在读取后清理快照。
- 暂停是工作线程内的控制等待；关闭应用时会取消活动工作并等待线程退出。
- 元数据解析由 `ParseWorker` 在独立 Qt 线程中执行。清空链接时调用 `cancel_parse(reset_preview=True)`；程序退出时也会先取消解析，再持久化队列和停止下载工作线程。

## GUI

- PySide6 `QApplication` 使用 Fusion 样式，`MainWindow` 根据主题生成 `QPalette` 与 QSS；`main.py` 尝试加载 `assets/su_downloader_icon.ico` 作为应用窗口图标（该图标文件当前未纳入 Git 仓库）。
- `MainWindow` 创建 `ConfigManager`、`HistoryDatabase` 和 `QueueManager`，装配下载页、历史页、设置页和系统托盘。
- 下载页负责解析、任务参数和任务列表；历史页支持搜索、删除与重新下载；设置页覆盖下载、字幕、网络认证和高级参数。
- 下载页在输入被清空时立即复位预览并请求取消后台解析；若完成信号已进入 Qt 事件队列，也会在写回 UI 前检查取消状态，防止旧标题和封面重新出现。
- 完成后可发送系统通知，托盘菜单提供显示窗口与退出入口。
- 2026-08-30 的主题更新由 `MainWindow` 读取 `appearance.theme_mode`，应用对应 `QPalette`/QSS；设置保存后立即刷新，`system` 模式还监听 Qt `colorSchemeChanged`。
- `styles.py` 用深/浅两套令牌统一窗口、侧栏、卡片、输入框、按钮、表格、滚动条、提示和任务状态颜色；任务卡不再用局部硬编码颜色，封面占位也改为主题对象属性。
- `GlassCard` 增加柔和阴影。Windows 11 支持时 `theme.py` 通过 DWM 请求 Acrylic、沉浸式深色标题栏和原生圆角；调用失败或系统不支持时回退普通窗口背景。

- `GlassComboBox` 使用透明圆角弹层和选项绘制代理，去除额外边框及阴影保留区，保留原生 `Qt.Popup` 的键盘、焦点和点击外部关闭行为。`GlassSpinBox` 绘制主题化箭头。
- 主窗口事件过滤器在 `QDialog` 显示时同步原生 DWM 边框与深浅色标题栏；下拉弹层关闭额外的 DWM 矩形边框；下拉框（`GlassComboBox`）与数值步进框（`GlassSpinBox`）均忽略滚轮事件，让父级滚动区域继续滚动，避免页面滚动时误改选项。

## 数据库与历史记录

- `HistoryDatabase` 使用 SQLite，数据库路径为 `windows/database/history.db`，连接启用 WAL 模式。
- `downloads` 表保存任务 ID、标题、URL、保存路径、文件大小、时间、状态、站点、封面、任务选项和错误信息。
- 对 `download_time` 和 `title` 建有索引；历史搜索覆盖标题、URL 和保存路径。
- 同一 `task_id` 再次完成时先删除旧行再插入，避免同一任务重试产生重复历史。

## 配置文件

- `ConfigManager` 将用户设置保存到 `windows/config/config.json`，采用临时文件加 `os.replace()` 的方式替换写入。
- 默认配置分为 `appearance`、`download`、`subtitles`、`network`、`advanced` 五组。
- `appearance.theme_mode` 支持 `system`、`dark`、`light`，缺失或非法值归一为 `system`；默认跟随系统。
- 下载配置包括目录、画质、格式、并发、重试、站点分类、冲突策略和限速。
- 网络配置包括代理、浏览器 Cookie 和 cookies.txt 文件；高级配置包括 yt-dlp 参数和 FFmpeg 路径。
- 相对下载目录以 `windows/` 为项目根目录解析。

## Cookie 流程

Windows 端没有内置 WebView 登录，认证来源为设置中的浏览器配置或用户提供的 Cookie 文件：

```text
SettingsPage
  → ConfigManager 保存 cookies_from_browser 或 cookie_file
  → 普通解析/下载：转换为 yt-dlp 的 cookiesfrombrowser/cookiefile
  → 抖音网页高清解析：先使用匿名 Playwright 上下文，失败后按需加载 Cookie
  → 普通 yt-dlp 按站点认证设置处理
```

自 `a1b7bcb` 起抖音网页播放器先使用匿名浏览器上下文；失败后才按需读取已配置的 Cookie，如果有可用 Cookie，则以独立上下文重试（Cookie 尝试最长 30 秒）。匿名成功时无需读取 Cookie。普通 yt-dlp 遇到特定 Cookie 会话错误时，`VideoParser` 会移除 Cookie 后匿名重试，并在结果中写入 `cookie_fallback`；后续下载沿用匿名回退。

## 从独立实验到 Windows 接入

提交 `ea46b1cb485d562f42a3453c2208060d6b4d0df8` 先在 `experiments/douyin-hd-test/` 建立 Python Demo，验证 Playwright 读取抖音网页播放器高清候选、FFprobe 探测和 FFmpeg 无损合并流程。

提交 `050773fa8c65090558e4a6bf3ee7b5847a110620` 随后在 `windows/core/douyin_resolver.py` 落地生产实现，并接入 `VideoParser`、`DownloadWorker`、画质选择、依赖和测试。Windows 生产代码不导入实验包；实验目录继续作为隔离的验证样例保留。

提交 `b2bd7f1117068e762e3eaf58fd9b373a3b98bee2` 在该生产实现上继续增加可取消解析、FFprobe 子进程终止、音频 URL/大小字段兼容和 UI 旧结果防回填，并增加预取消、解析线程取消和清空输入行为测试。该提交标题以 Android 抖音图集为主，但 Windows 文件改动可以由 Git 明确确认，因此单独记入本文件。

## Windows 主题系统更新（2026-08-30）

状态：已完成代码接入与离线测试。

- 新增 `ui/theme.py`，负责主题值归一化、系统深浅色判断和 Windows DWM 属性调用。
- `main.py` 不再启动时写死单一 `APP_STYLE`；`MainWindow` 在配置加载后生成调色板和样式，并在窗口显示后同步原生背景。
- 设置页新增“跟随系统 / 深色 / 浅色”三段选择，保存后走既有 `settings_saved` 链路立即应用。
- 跟随系统模式监听 `QStyleHints.colorSchemeChanged`；固定深色或浅色时忽略后续系统切换。
- 深/浅主题令牌使用中性系统色和蓝色强调色，覆盖导航、卡片、表单、按钮、表格、滚动条、菜单、提示及任务状态。
- Windows 11 DWM 请求包括沉浸式深色标题栏、圆角偏好与 Acrylic 系统背景；所有调用都以返回值判断，失败时不阻断应用。
- 新增 `tests/test_theme.py`，验证模式归一化、显式/系统主题解析、核心颜色令牌和配置持久化。
- 2026-08-30 执行 Windows 全量 `pytest -q`：76 项通过；执行 `python -m compileall -q config core database ui main.py`：通过。

边界：尚未记录 Windows 10/11 真机下系统主题实时切换、Acrylic、高对比度和不同 DPI 的人工视觉验收；不将离线测试扩写为这些界面效果已全部验证。

追溯：`9c634b15429719256504a0607cdc59dc40ccd8fe`。

## Windows 玻璃界面与抖音回退完善（2026-08-30 至 2026-10-25）

状态：实现已提交，并增加回归测试代码。

- `a1b7bcb`（2026-08-30）将抖音网页高清解析调整为匿名优先，匿名失败后才读取 Cookie（重试最长 30 秒），成功时不加载 Cookie；失败时仍可回退通用 yt-dlp。
- `a1b7bcb` 同时新增自定义玻璃下拉列表（`GlassComboBox` / `GlassComboPopupView`）与步进框（`GlassSpinBox`），实现悬停/选择状态、透明圆角、阴影边距清理以及主窗口、对话框与弹层的 DWM 边框适配（`apply_windows_dialog_frame`、`suppress_windows_popup_frame`），并更新下载、历史、设置界面。
- `99fbe8c`（2026-10-25）在 `main.py` 中尝试为 `QApplication` 加载 `assets/su_downloader_icon.ico`（图标文件当前未纳入仓库）；`GlassComboBox` 与 `GlassSpinBox` 忽略滚轮事件，页面滚动时不会误改下拉选项或数值。
- `test_douyin_resolver.py` 增加匿名超时后 Cookie 重试、匿名成功不加载 Cookie 的测试；`test_combo_box.py` 覆盖弹层标志、键盘回车和 Esc、悬停及点击外部关闭、滚轮不改值；`test_theme.py` 覆盖主窗口、对话框与弹层的原生边框设置。历史记录未提供这两个后续提交的完整测试运行总数与人工视觉验收。
- 队列、历史、恢复与配置机制仍由 Windows 独立实现。后续 Android Flutter 迁移及 WebView 解析不依赖本端的 Playwright 实现。

## Git 历史

| 时间（Asia/Shanghai） | Commit | 已确认内容 |
| --- | --- | --- |
| 2026-08-22 15:25 | `b9af5f113f8b65f9571ec84e69962d4d3575207f` | Windows 初版：PySide6 GUI、yt-dlp 解析/下载、格式化、抖音图集、并发队列、SQLite 历史、配置、日志与测试。 |
| 2026-08-22 21:39 | `70ef217f97cba9902b3bf9bec82b8f51ccd12294` | 主要为 Android 初版；同时修改了当时仓库根目录的 `ui/main_window.py` 两行。提交标题未说明该 Windows 改动的具体目的。 |
| 2026-08-23 18:03 | `79a6ca341d652f06851783a597f3392dee75f07d` | 优化 Windows 实况图“原图 + 动态 MP4”、GIF/动图保存逻辑与提示，并新增图集测试。 |
| 2026-08-25 06:57 | `050773fa8c65090558e4a6bf3ee7b5847a110620` | 接入抖音网页高清解析：Playwright 获取候选，FFprobe 探测，yt-dlp 下载与 FFmpeg 合并；新增 540p、失败回退和集成测试。 |
| 2026-08-25 08:22 | `b2bd7f1117068e762e3eaf58fd9b373a3b98bee2` | 增强 Windows 抖音解析：增加解析取消、FFprobe 子进程终止、音频 URL/大小字段兼容、清空输入和退出时取消，并补充相关测试。 |
| 2026-08-30 00:22 | `9c634b15429719256504a0607cdc59dc40ccd8fe` | 新增 Windows 跟随系统/深色/浅色主题、全局主题令牌、设置即时应用、DWM Acrylic/圆角回退及主题测试。 |
| 2026-08-30 16:14 | `a1b7bcb` | Windows 玻璃下拉/步进控件、DWM 边框适配、抖音网页匿名优先解析及对应回归测试。 |
| 2026-10-25 12:55 | `99fbe8c` | 尝试加载 Windows 应用图标；下拉框和数值步进框忽略滚轮防误改。 |

多平台目录重构提交 `716c6af94c1ff8ca31cc883eb6a771eb4d5cc64d` 统一记录在《优化记录》和《架构说明》中。

## 无法确认的历史信息

- Git 历史只有 2026-08-22 之后的记录，无法确认该初始提交之前是否存在未导入仓库的 Windows 开发历史。
- `.venv/`、`config/config.json`、`database/history.db`、`pending_tasks.json`、Cookie、日志和下载目录均不在 Git 中，无法从提交历史还原其创建与变更时间。
- 当前仓库没有可确认的 Windows 打包提交，因此无法记录 EXE/安装器的既往构建操作。
- 抖音网页高清能力依赖抖音网页结构、本机 Chrome/Edge、Cookie、网络、地区和站点风控，无法仅凭离线测试保证任意链接始终提供指定分辨率或帧率。
- `b2bd7f1117068e762e3eaf58fd9b373a3b98bee2` 可以确认增加了测试代码，但现有 Git 记录没有保存该提交当时完整测试命令和运行输出，因此本文不把“新增测试”扩写成未经证实的完整测试通过记录。
- Android `v1.6.0` 的 GIF 目标体积、Compose Pager 和实况合成进度不能记录为 Windows 已支持功能；两端仍是独立实现。
- Windows 主题已通过离线逻辑测试和 Python 编译检查，但系统主题事件、DWM Acrylic、标题栏、圆角、高对比度和不同 DPI 的真实显示效果尚无可确认的人工验收记录。
- 2026-08-30 后新增的玻璃控件、DWM 边框与匿名优先解析有提交及测试代码；未找到当时的完整测试输出，不能沿用旧 76 项测试结果作为新版本验证结论。

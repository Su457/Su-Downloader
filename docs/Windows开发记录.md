# Windows 开发记录

## 记录基线

- 本文基于当前仓库 `main` 分支、HEAD `833200ecdc8b5c6dddf91ce49b8142534901f0af` 整理。
- 结论来自 Git 历史、Windows 源码、`requirements.txt`、README 和默认配置定义。
- 用户本地的 `config/config.json`、`database/history.db`、Cookie、下载文件与日志均被 Git 忽略；本文只记录其机制和路径，不读取或记录用户数据。

## Python 环境与依赖

- 支持环境：Windows 10/11，Python 3.10 或更高版本。
- 当前仓库根目录的 `.venv/pyvenv.cfg` 显示本地虚拟环境使用 Python 3.12.6；`.venv/` 被 Git 忽略，不属于可复现的仓库内容。
- Python 依赖：`PySide6>=6.7.0,<7.0.0`、`yt-dlp[default]==2026.8.19`。
- FFmpeg 是外部程序，要求 `ffmpeg`、`ffprobe` 可从 `PATH` 访问，或通过设置指定目录。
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
├── requirements.txt         # PySide6 与 yt-dlp 依赖
├── config/
│   ├── settings.py          # 默认配置、线程安全读写与路径解析
│   └── config.json          # 用户配置；运行时生成，Git 忽略
├── core/
│   ├── app_log.py           # 日志初始化与轮转
│   ├── downloader.py        # yt-dlp 下载工作线程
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
│   ├── settings_page.py     # 设置界面
│   └── styles.py            # Liquid Glass 风格样式
├── downloads/               # 默认下载目录；内容被 Git 忽略
└── logs/                    # 运行日志；Git 忽略
```

## 下载核心与 yt-dlp 调用

- `VideoParser.parse()` 使用 `yt_dlp.YoutubeDL(options).extract_info(url, download=False)` 解析媒体信息。
- `DownloadWorker.run()` 使用同一 Python API 的 `extract_info(url, download=True)` 下载，不通过外部 `yt-dlp.exe` 或 shell 命令。
- `build_ydl_options()` 统一生成输出模板、临时目录、画质、容器、音频提取、字幕、重试、覆盖策略、限速、代理、Cookie、FFmpeg 路径和高级参数。
- 视频支持 MP4、MKV、WEBM 合并目标；音频路径使用 yt-dlp 的 `FFmpegExtractAudio` 后处理器，字幕嵌入使用 `FFmpegEmbedSubtitle`。
- `DownloadWorker` 运行在 Qt 工作线程中，通过 Signal 上报状态、进度、完成、取消和错误。

## 平台识别逻辑与支持范围

平台处理分成三层：

1. `extract_media_url()` 从纯链接或分享文本中提取 URL，并优先选择已知媒体域名。
2. `VideoParser` 对抖音图集做专用分流，其余链接交给 yt-dlp 提取器。
3. yt-dlp 返回的 `extractor_key`/`extractor` 写入 `site`，`site_directory()` 再映射为自动分类目录。

源码中可明确确认的优先识别域名包括：YouTube/YouTu.be、Bilibili/b23.tv、抖音、TikTok、Twitter/X、Instagram。自动分类映射还包含 Facebook、Reddit、Vimeo；未命中的站点进入 `Other`。

支持范围应按以下边界理解：

- 上述名单是项目自有的链接优先识别和目录分类名单，不是完整的下载站点白名单。
- 任意合法 HTTP(S) URL 都可继续交给 yt-dlp；能否解析和下载取决于当前安装的 yt-dlp 提取器、站点状态、Cookie 和网络环境。
- 抖音图集不依赖 yt-dlp，使用 `gallery.py` 的专用解析器；抖音视频仍走 yt-dlp。
- 提交 `8ed9ebd9105af848323ecd740270cc0627798947` 已确认增强实况图“原图 + 动态 MP4”和 GIF/动图保存逻辑。

## 下载队列与流程

```text
粘贴链接/分享文本
  → DownloadPage 调用解析线程
  → VideoParser 提取并归一化媒体信息
  → 用户选择类型、画质、格式、字幕、目录与冲突策略
  → 创建 DownloadTask
  → QueueManager.add_task()
  → 并发槽位可用时创建 DownloadWorker/QThread
  → build_ydl_options()
  → yt_dlp.YoutubeDL.extract_info(download=True)
  → FFmpeg 后处理（按任务需要）
  → 更新 SQLite 历史与 UI/系统通知
```

- 默认并发数为 2，可配置；队列支持暂停、继续、取消、重试、删除和清理已结束任务。
- `persist_pending()` 把运行状态任务保存为 `database/pending_tasks.json`；`MainWindow` 初始化时调用 `restore_pending()` 重新入队，并在读取后清理快照。
- 暂停是工作线程内的控制等待；关闭应用时会取消活动工作并等待线程退出。

## GUI

- PySide6 `QApplication` 使用 Fusion 样式和自定义 `APP_STYLE`。
- `MainWindow` 创建 `ConfigManager`、`HistoryDatabase` 和 `QueueManager`，装配下载页、历史页、设置页和系统托盘。
- 下载页负责解析、任务参数和任务列表；历史页支持搜索、删除与重新下载；设置页覆盖下载、字幕、网络认证和高级参数。
- 完成后可发送系统通知，托盘菜单提供显示窗口与退出入口。

## 数据库与历史记录

- `HistoryDatabase` 使用 SQLite，数据库路径为 `windows/database/history.db`，连接启用 WAL 模式。
- `downloads` 表保存任务 ID、标题、URL、保存路径、文件大小、时间、状态、站点、封面、任务选项和错误信息。
- 对 `download_time` 和 `title` 建有索引；历史搜索覆盖标题、URL 和保存路径。
- 同一 `task_id` 再次完成时先删除旧行再插入，避免同一任务重试产生重复历史。

## 配置文件

- `ConfigManager` 将用户设置保存到 `windows/config/config.json`，采用临时文件加 `os.replace()` 的方式替换写入。
- 默认配置分为 `download`、`subtitles`、`network`、`advanced` 四组。
- 下载配置包括目录、画质、格式、并发、重试、站点分类、冲突策略和限速。
- 网络配置包括代理、浏览器 Cookie 和 cookies.txt 文件；高级配置包括 yt-dlp 参数和 FFmpeg 路径。
- 相对下载目录以 `windows/` 为项目根目录解析。

## Cookie 流程

Windows 端没有内置 WebView 登录，认证来源为设置中的浏览器配置或用户提供的 Cookie 文件：

```text
SettingsPage
  → ConfigManager 保存 cookies_from_browser 或 cookie_file
  → apply_network_options() 转为 yt-dlp 的 cookiesfrombrowser/cookiefile
  → 解析和下载共用 apply_shared_runtime_options()
  → yt-dlp 按站点读取 Cookie
```

当解析遇到源码识别的 Cookie 会话错误时，`VideoParser` 会移除 Cookie 后匿名重试，并在结果中写入 `cookie_fallback`；后续下载会沿用匿名回退，避免再次携带已判定有问题的 Cookie。

## Git 历史

| 时间（Asia/Shanghai） | Commit | 已确认内容 |
| --- | --- | --- |
| 2026-08-22 15:25 | `8709aa8431bc544066cb7c5b1041ead0c5bbc98d` | Windows 初版：PySide6 GUI、yt-dlp 解析/下载、格式化、抖音图集、并发队列、SQLite 历史、配置、日志与测试。 |
| 2026-08-22 21:39 | `1bb7ee0d82b951fc4e3bfdfe25a561c885c7ad29` | 主要为 Android 初版；同时修改了当时仓库根目录的 `ui/main_window.py` 两行。提交标题未说明该 Windows 改动的具体目的。 |
| 2026-08-23 18:03 | `8ed9ebd9105af848323ecd740270cc0627798947` | 优化 Windows 实况图“原图 + 动态 MP4”、GIF/动图保存逻辑与提示，并新增图集测试。 |

多平台目录重构提交 `720159efe1c3cbfbcff0aabe42ee25c81a66361f` 统一记录在《优化记录》和《架构说明》中。

## 无法确认的历史信息

- Git 历史只有 2026-08-22 之后的记录，无法确认该初始提交之前是否存在未导入仓库的 Windows 开发历史。
- `.venv/`、`config/config.json`、`database/history.db`、`pending_tasks.json`、Cookie、日志和下载目录均不在 Git 中，无法从提交历史还原其创建与变更时间。
- 当前仓库没有可确认的 Windows 打包提交，因此无法记录 EXE/安装器的既往构建操作。

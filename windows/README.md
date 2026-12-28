# Su Downloader · Windows 版

## 开发现状

Windows 版处于**早期开发阶段**。目前主要开发和验证 Android 版，桌面端投入较少，更新节奏与 Android 版独立。想试用桌面端，可按下方[安装与运行](#安装与运行)从源码启动。

- **已有功能**　Windows 10/11 客户端使用 Python、PySide6 和 yt-dlp，支持视频、字幕、音频提取、图集下载、并发队列、未完成任务恢复、历史搜索、系统托盘和跟随系统的明暗主题。Windows 11 的玻璃效果在系统不支持时回退到普通背景。
- **运行限制**　合并音视频和转码需另行准备 FFmpeg。抖音网页高清解析依赖本机浏览器。关闭桌面进程后，后台下载也会停止。
- **与 Android 的差异**　Windows 使用自己的队列和数据库，重启后根据保存的参数重新创建未完成任务。Android 的前台服务、内置 WebView 登录和应用备份流程仅适用于手机端。
- **验证范围**　仓库已有解析、图集、队列和界面控件等[自动化测试](tests/)。当前版本在 Windows 10/11 上的安装、真实站点下载和中断恢复仍待完整验证。以往的验证结果见 [Windows 开发归档](../docs/archive/Windows开发记录.md)。

请只下载有权保存的内容，并遵守平台条款、版权规定和所在地法律。

## 功能与使用

- **解析与预览**　粘贴链接或分享文本，解析后可查看标题、作者、时长、封面、画质和预估大小。站点缺少部分元数据时，预览也会缺少对应信息。清空输入会取消当前解析、复位预览，避免旧结果回填。
- **视频和字幕**　单个任务可选自动最佳、2160p、1440p、1080p、720p、540p 或 480p，输出格式有 MP4、MKV、WEBM。可下载字幕、用逗号分隔多个语言代码，或选择嵌入字幕。没有原生 WEBM 视频流时，界面会提示改用 MP4。
- **音频和图集**　仅音频支持 MP3 和 FLAC。抖音图集支持分享短链和网页链接，每个图集单独建文件夹，按 `01`、`02` 等序号保存图片、动图或实况素材。
- **文件与目录**　可设默认目录、为单个任务指定目录或按站点自动分类。普通下载支持自定义文件名和 yt-dlp 模板，如 `%(title)s`。同名冲突可选择自动重命名、跳过或覆盖。
- **队列与历史**　默认最多同时运行 2 个任务，可在设置中调整。任务卡片提供暂停、继续、取消和重新下载等操作。历史页支持按标题、网址和保存路径搜索。
- **桌面交互**　系统托盘可用时，可从托盘显示窗口或退出，并接收下载完成通知。主题可跟随系统或固定为深色、浅色，保存后生效。Windows 11 支持时启用 Acrylic 背景、沉浸式标题栏和原生圆角，下拉弹层和对话框适配 DWM 边框。下拉框和数值步进框忽略滚轮，避免翻页时误改。

## 安装与运行

安装 Python 3.10 或更高版本。在仓库根目录打开 PowerShell，进入 Windows 客户端目录。

```powershell
cd windows
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe main.py
```

[requirements.txt](requirements.txt) 记录应用依赖。使用虚拟环境里的解释器可以避免混用仓库根目录或实验环境中的依赖。

| 功能 | 外部环境 |
| --- | --- |
| 合并、转码、字幕和媒体探测 | 单独安装 FFmpeg，确保 `ffmpeg` 和 `ffprobe` 在 PATH 中，或在设置中指定目录 |
| YouTube JavaScript 挑战 | 推荐 Node.js 22+ 或 Deno 2.3+，程序也可探测 QuickJS。默认依赖包含 yt-dlp-ejs |
| 抖音网页高清解析 | Playwright 调用本机 Chrome 或 Edge |

FFmpeg 需另行安装。若在设置中指定目录，请选择同时包含 `ffmpeg.exe` 与 `ffprobe.exe` 的目录。上面的命令直接从源码启动客户端，不会生成 EXE 或安装器。

## 队列管理与文件安全

启动或下载中的任务可以暂停。**暂停仍占用并发名额**。如果所有名额都被暂停的任务占用，排队任务会继续等待。已完成、失败或取消的任务可以重新入队。

| 操作 | 对队列、历史和文件的影响 |
| --- | --- |
| 清空已结束 | 批量移除已完成、失败和已取消的任务卡片，保留历史和磁盘文件。 |
| 在历史页删除记录 | 删除所选历史记录，保留磁盘文件。 |
| 在已结束的任务卡片上点“删除”，确认“删除任务及文件” | 程序移除任务、删除对应历史并尝试清理结果和临时文件。图集会清理整个任务文件夹。 |

运行中的任务需先取消，等任务结束后再删除。删除前请确认输出目录和文件名，特别是图集目录中是否另存了其他文件。如果文件被占用等原因导致清理不完整，程序会提示失败，任务和历史记录仍会移除。

## 设置与排障

### 网络、认证和站点变化

- 在“设置 → 网络与认证”配置 HTTP、HTTPS、SOCKS4 或 SOCKS5 代理。普通下载限速可填 `5M`、`512K`，留空或填 `0` 表示不限速。高级参数仅支持程序允许的部分 yt-dlp 选项。
- YouTube 提示登录验证时，可选择已登录的浏览器或配置自行导出的 Netscape 格式 Cookie 文件并保存。浏览器占用凭据时可先关闭浏览器再解析。遇到 JavaScript 挑战，检查 Deno、Node.js 或 QuickJS 是否在 `PATH` 中。
- 设置页可以检查 yt-dlp 版本，检查本身不会自动升级。若怀疑站点变化导致解析失败，可在独立测试环境对比新版 yt-dlp。日常环境按依赖清单安装，项目升级需另行验证兼容性。

### 抖音视频与图集

视频优先用 Playwright 匿名打开桌面网页，解析失败后按需使用已配置的 Cookie 重试。网页解析器报告失败时，程序再尝试通用 yt-dlp 解析。清空输入或退出会中止当前解析中的网页等待和 FFprobe 探测。

网页路径根据播放器返回的候选选择视频，同等分辨率下优先高帧率。解析器兼容 `playAddr`、`urlList`、`playApi` 等音频地址字段。分离的音视频由 yt-dlp 下载、FFmpeg 合并。遇到验证页或缺少预期画质时，可检查登录状态与浏览器可用性。最终画质和帧率取决于站点实际返回。

图集使用独立的解析器和下载线程，参与同一队列的并发调度，但不受普通下载限速控制。

## 用户数据与恢复

以下路径以 `windows/` 为基准。

| 路径 | 用途 |
| --- | --- |
| `downloads/` | 默认下载目录。自定义目录可填写绝对路径。 |
| `config/config.json` | 用户设置。`appearance.theme_mode` 接受 `system`、`dark`、`light`，缺失或无效时跟随系统。 |
| `database/history.db` | SQLite 下载历史，首次运行时创建。 |
| `database/pending_tasks.json` | 正常退出时保存的未完成任务快照。 |
| `logs/su-downloader.log` | 轮转日志，最多保留 3 个备份。 |

正常退出时，程序取消解析、保存未完成任务，再停止下载线程并等待退出，最后关闭数据库。强制退出可能留下未写完的文件或未保存的状态。

下次启动时，程序读取快照、尝试删除快照文件，再将有效条目作为新任务入队。快照保存链接、文件名、目录、画质、字幕等参数，**不保留原任务 ID、暂停状态或进度**。先前暂停的任务可能自动开始下载，能否续传取决于下载器、站点和本地文件。

Cookie 是登录凭据。请勿分享或提交 Cookie、个人配置、历史库、任务快照或未脱敏的日志。排障时请隐去链接中的签名参数、代理凭据和个人路径。

## 项目结构

```text
windows/
├── main.py                  # 应用入口
├── core/
│   ├── app_log.py          # 日志初始化与轮转
│   ├── downloader.py       # yt-dlp 下载、进度控制与后处理
│   ├── douyin_resolver.py  # 抖音网页高清流解析
│   ├── formatter.py        # 参数、路径及显示格式化
│   ├── gallery.py          # 抖音图集解析与图片下载
│   ├── models.py           # 下载任务模型与状态常量
│   ├── parser.py           # 从分享文本提取链接、选择解析路径
│   └── queue_manager.py    # 并发队列与任务控制
├── ui/
│   ├── components.py       # 通用玻璃卡片与任务卡片
│   ├── download_page.py    # 链接解析、任务参数与队列交互
│   ├── history_page.py     # 历史记录
│   ├── main_window.py      # 主窗口、托盘、退出与队列恢复
│   ├── settings_page.py    # 设置与主题选择
│   ├── styles.py           # 深/浅主题令牌、QSS 与 QPalette
│   └── theme.py            # 主题模式解析、系统配色和 Windows DWM 背景
├── database/
│   └── database.py         # SQLite 历史记录
├── config/
│   └── settings.py         # 配置读写
├── tests/                  # 队列、图集、解析、主题和控件测试
└── requirements.txt
```

## 开发与测试

在 `windows/` 下运行，测试依赖 pytest。

```powershell
.\.venv\Scripts\python.exe -m pip install pytest
.\.venv\Scripts\python.exe -m pytest -q
```

线程、恢复与认证流程见[架构说明](../docs/架构说明.md)。历史设计与验证见 [Windows 开发归档](../docs/archive/Windows开发记录.md)。网页高清解析的独立复现方法和接入边界见[抖音实验说明](../experiments/douyin-hd-test/README.md)。

## 许可与第三方依赖

本项目自行编写的 Windows 代码与文档按 [GPL-3.0-only](LICENSE) 提供。当前从源码运行时，Python 环境按 [requirements.txt](requirements.txt) 安装依赖，FFmpeg、FFprobe 和浏览器由用户另行准备。

| 组件 | 许可与来源 |
| --- | --- |
| PySide6 / Qt | [Qt for Python](https://doc.qt.io/qtforpython-6/licenses.html) 提供 LGPLv3、GPLv2、GPLv3 和商业许可选项。具体模块及随附第三方库的条款见安装包中的许可文件。 |
| yt-dlp | [项目主体采用 Unlicense](https://github.com/yt-dlp/yt-dlp#licensing)，所选附加依赖和发行包内的第三方组件各有许可。 |
| Playwright | [Python 客户端采用 Apache-2.0](https://github.com/microsoft/playwright-python/blob/main/LICENSE)。浏览器发行包适用各自的条款。 |
| FFmpeg / FFprobe | [许可取决于构建配置和外部库](https://ffmpeg.org/legal.html)。可用 `ffmpeg -L` 和 `ffmpeg -buildconf` 查看本机版本的许可与构建参数。 |

## 开发记录

2026-12-21 核对：Windows 在 `dfb8475` 和 `97f2c3e` 中独立完善主题玻璃下拉/步进控件、DWM 边框适配、匿名优先解析、应用图标加载和滚轮防误改交互。Android 后续的 Flutter 界面、WebView 抖音解析、GIF 目标体积压缩等能力由 Android 自身实现；两端的队列、历史和用户数据保持独立。

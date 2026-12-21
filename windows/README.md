# Su Downloader · Windows 版

Su Downloader 是一款面向个人长期使用的 Windows 桌面视频/音频下载管理器。它使用 PySide6 构建界面，以 yt-dlp 负责解析和下载，并通过 FFmpeg 完成音视频合并、转码和字幕嵌入。

## 功能

- 解析 yt-dlp 支持的网站链接并展示标题、作者、时长、封面、画质与预估大小
- 抖音视频优先读取网页播放器高清流，支持 4K、2K、1080p、720p、540p 等候选；同清晰度默认选择最高帧率
- 元数据解析支持主动取消：清空链接或退出程序时停止 Playwright 等待和 FFprobe 探测，避免旧解析结果重新填回界面
- 下载抖音图集（图文）：整个图集保存到独立文件夹，图片按 01、02… 编号，支持 App 分享短链与网页链接
- 下载视频、视频与字幕、仅音频、MP3，并支持 MP4、MKV、WEBM、MP3、FLAC
- 选择 4K、2K、1080p、720p、540p、480p 或自动最佳画质
- 自定义文件名及 yt-dlp 命名模板
- 设置全局目录、单任务目录、站点自动分类、下载限速与文件冲突策略
- 管理并发任务，支持暂停、继续、取消、删除、重新下载和一键清空已结束任务
- 退出时未完成的任务自动保存，下次启动恢复队列
- 使用 SQLite 保存可搜索的下载历史
- 配置 HTTP/SOCKS 代理、浏览器/Cookie 文件认证、FFmpeg 路径和 yt-dlp 高级参数
- 下载完成后发送系统通知，托盘菜单支持快速显示窗口与退出
- 内置 yt-dlp 版本检查，运行日志自动写入 `logs/` 目录便于排查问题
- 支持跟随 Windows、深色和浅色主题；保存设置后立即切换，跟随系统模式会响应系统配色变化
- Windows 11 支持时启用 Acrylic 系统背景、沉浸式标题栏和原生圆角，不支持时自动使用普通主题背景；玻璃下拉弹层及对话框适配原生 DWM 边框，下拉框和数值步进框忽略滚轮防止翻页误改

## 环境要求

- Windows 10/11
- Python 3.10 或更高版本
- FFmpeg（`ffmpeg` 与 `ffprobe` 可通过 `PATH` 访问，或在设置页指定 FFmpeg 目录）
- Node.js 22 或更高版本，或 Deno 2.3 或更高版本（YouTube JavaScript Challenge）
- Chrome 或 Edge（抖音网页高清解析由 Playwright 驱动已安装的系统浏览器）

FFmpeg 是独立程序，不会由 `pip` 安装。可从 FFmpeg 官方构建或可信的 Windows 构建来源下载，解压后将包含可执行文件的 `bin` 目录加入 `PATH`。

## 安装与运行

进入仓库的 `windows` 目录并打开 PowerShell：

```powershell
python -m venv .venv
.venv\Scripts\Activate.ps1
python -m pip install -r requirements.txt
python main.py
```

程序不会生成 EXE、安装器，也不包含自动更新功能。

## 项目结构

```text
windows/
├── main.py                  # 应用入口
├── core/
│   ├── app_log.py          # 日志初始化与轮转
│   ├── downloader.py       # yt-dlp 下载工作线程
│   ├── douyin_resolver.py  # 抖音网页高清流解析
│   ├── formatter.py        # 参数、路径及显示格式化
│   ├── gallery.py          # 抖音图集解析与图片下载
│   ├── models.py           # 下载任务模型与状态常量
│   ├── parser.py           # 视频信息解析
│   └── queue_manager.py    # 并发队列与任务控制
├── ui/
│   ├── components.py       # 通用玻璃卡片与任务卡片
│   ├── download_page.py    # Dashboard
│   ├── history_page.py     # 历史记录
│   ├── main_window.py      # 主窗口与页面联动
│   ├── settings_page.py    # 设置与主题选择
│   ├── styles.py           # 深/浅主题令牌、QSS 与 QPalette
│   └── theme.py            # 主题模式解析、系统配色和 Windows DWM 背景
├── database/
│   └── database.py         # SQLite 历史记录
├── config/
│   ├── config.json         # 用户配置
│   └── settings.py         # 配置读写
├── downloads/              # 默认下载目录
└── requirements.txt
```

## 数据与配置

- 配置保存在 `config/config.json`。
- 外观配置保存在 `appearance.theme_mode`，有效值为 `system`、`dark`、`light`；缺失或无效值按 `system` 处理。
- 下载历史保存在 `database/history.db`，首次运行时自动创建。
- 退出时未完成任务保存在 `database/pending_tasks.json`，下次启动自动恢复并清理。
- 运行日志写入 `logs/su-downloader.log`（自动轮转，最多保留 3 个备份）。
- 默认下载到项目下的 `downloads` 目录；相对路径以项目根目录为基准。
- 软件关闭时会先取消仍在运行的元数据解析和下载，并等待工作线程安全结束（长时间无响应时可选择强制退出），再关闭 SQLite 连接。

## 使用提醒

请只下载你有权保存的内容，并遵守内容平台条款、版权规定及所在地法律。部分网站可能需要登录 Cookie、代理或较新的 yt-dlp 版本；遇到站点解析变化时，可先运行：

```powershell
python -m pip install --upgrade yt-dlp
```

YouTube 出现“Sign in to confirm you're not a bot”时，请在“设置 → 网络与认证”中选择已登录 YouTube 的浏览器并保存，建议先关闭浏览器再解析。也可以选择自行导出的 Netscape 格式 `cookies.txt`；Cookie 属于敏感登录凭据，请勿分享或提交到版本控制。

当前版本的 YouTube 解析还需要 JavaScript Challenge 运行时。程序会自动使用系统 `PATH` 中的 Deno、Node.js 或 QuickJS；通过 `requirements.txt` 安装时会同时安装官方 `yt-dlp-ejs` 组件。

抖音说明：视频会优先读取桌面网页播放器提供的独立视频流与音频流，再交给现有 yt-dlp 下载和 FFmpeg 无损合并；解析器兼容播放器把音频地址放在 `playAddr`、`urlList` 或 `playApi` 的情况。网页高清解析优先使用匿名上下文，失败时再按需读取已配置的 Cookie 重试（Cookie 尝试最长 30 秒），最终回退到原有 yt-dlp 路径。遇到验证页、受限内容或清晰度缺失时，可在“设置 → 网络与认证”中选择已登录抖音的浏览器或配置 Netscape 格式的 `cookies.txt`。清空链接会取消当前解析并复位预览；图集继续使用内置图集解析器，图集下载不受“下载限速”设置约束，每个图集保存为以文件名命名的文件夹，图片按序号编号存放。

## 开发记录

Windows 的模块说明、下载流程、Cookie 机制和完整 Git 历史见 [`../docs/Windows开发记录.md`](../docs/Windows开发记录.md)。抖音网页高清实验与生产接入的边界见 [`../experiments/douyin-hd-test/README.md`](../experiments/douyin-hd-test/README.md)。

2026-12-21 核对：Windows 在 `dfb8475` 和 `97f2c3e` 中独立完善主题玻璃下拉/步进控件、DWM 边框适配、匿名优先解析、应用图标加载和滚轮防误改交互。Android 后续的 Flutter 界面、WebView 抖音解析、GIF 目标体积压缩等能力由 Android 自身实现；两端的队列、历史和用户数据保持独立。

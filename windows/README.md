# Su Downloader · Windows 版

Windows 10/11 桌面客户端，使用 Python、PySide6 和 yt-dlp。支持视频、字幕、音频提取、图集下载、并发队列、未完成任务恢复、历史搜索、系统托盘和跟随系统的明暗主题。Windows 11 的玻璃效果在系统不支持时回退到普通背景。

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

## 使用和排障

- 粘贴链接或分享文本，选择画质、格式、文件名和目录。队列支持暂停、继续、取消、重试、删除及清空已结束任务。
- 抖音视频优先匿名解析网页，失败后按需尝试已配置的 Cookie，再回退到通用解析。清空输入可取消解析。清晰度和帧率取决于站点实际返回。
- 抖音图集保存在独立目录，按序号保存图片、动图或实况素材。图集有独立的下载线程，不受普通下载限速控制。
- 需要登录时，在“设置 → 网络与认证”选择浏览器或 Netscape 格式的 Cookie 文件。浏览器占用凭据时可先关闭浏览器。请勿分享或提交 Cookie、个人配置及未脱敏日志。
- 若怀疑站点变化导致解析失败，可在独立测试环境对比新版 yt-dlp。日常环境按依赖清单安装，项目升级需另行验证兼容性。

## 用户数据

相对路径以 `windows/` 为基准。默认下载目录为 `downloads/`，用户配置在 `config/config.json`，历史在 `database/history.db`，轮转日志在 `logs/su-downloader.log`。

正常退出时，程序取消解析、保存未完成任务并等待下载线程结束，再关闭数据库。下次启动会从 `database/pending_tasks.json` 恢复队列。强制退出前请留意尚未保存的工作。

## 开发与测试

在 `windows/` 下运行，测试依赖 pytest。

```powershell
.\.venv\Scripts\python.exe -m pip install pytest
.\.venv\Scripts\python.exe -m pytest -q
```

线程、恢复与认证流程见[架构说明](../docs/架构说明.md)。历史设计与验证见 [Windows 开发归档](../docs/archive/Windows开发记录.md)。

## 开发记录

2026-12-21 核对：Windows 在 `dfb8475` 和 `97f2c3e` 中独立完善主题玻璃下拉/步进控件、DWM 边框适配、匿名优先解析、应用图标加载和滚轮防误改交互。Android 后续的 Flutter 界面、WebView 抖音解析、GIF 目标体积压缩等能力由 Android 自身实现；两端的队列、历史和用户数据保持独立。

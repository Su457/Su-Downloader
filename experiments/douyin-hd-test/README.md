# 抖音网页高清解析实验

独立的 Python 命令行实验，用于验证抖音桌面网页播放器的媒体候选、帧率选择与 FFmpeg 无损合并。实验输出不进入生产客户端的队列、历史或配置。Windows 的 Playwright 和 Android 的 WebView 各自独立实现，详见[架构说明](../../docs/架构说明.md)。

请只下载你有权保存的内容，并遵守平台条款、版权规定及所在地法律。

## 为什么不是只调用 yt-dlp

2026-08-25 对示例链接的实测结果：

- 匿名 yt-dlp 返回“需要新鲜 Cookie”。
- 带现有 Cookie 的 yt-dlp 可以解析，但当次只列出最高 1280×720、30fps 的普通合并流。
- 抖音桌面网页播放器运行后的 `bitRateList` 同时列出了 3840×2160、60fps、H.265 高清候选。

实验用 Playwright 读取网页播放器数据，以 FFprobe 校验候选。若网页只提供音视频合并流，则下载一次后通过 FFmpeg 无损拆流，便于分别验证视频和音频轨道。

## 模块结构

```text
douyin-hd-test/
├── README.md
├── requirements.txt
├── run.py                  # 命令行入口
├── src/douyin_hd_test/
│   ├── models.py            # 媒体流、解析结果和合并流识别
│   ├── douyin_resolver.py   # DouyinResolver：视频 ID、网页数据、流选择与 ffprobe 验证
│   ├── downloader.py        # Downloader：带进度与备用 URL 的 HTTP 下载
│   ├── ffmpeg_merger.py     # FFmpegMerger：无损拆流、合并与结果验证
│   └── cli.py               # 最小命令行流程
└── test/
    ├── test_douyin_resolver.py
    └── test_ffmpeg_merger.py
```

### 从网页到输出文件

1. `DouyinResolver` 用 Playwright 启动浏览器，读取网页播放器生成的 `bitRateList` 和 `bitRateAudioList`。视频按指定画质与帧率筛选，音频优先选有可用地址且码率最高的候选。
2. FFprobe 检查选中地址的实际轨道。没有独立音频候选时，解析器会检查视频源中是否含有音轨。缺少视频或音频轨道会终止实验。
3. `Downloader` 先写入 `.part` 临时文件，下载失败时会尝试备用地址。音视频来自不同地址时，分别保存为 `video.mp4` 和 `audio.mp4`。两者首选地址相同时，只下载一次到 `.work/source.mp4`，由 FFmpeg 无损拆出两个中间文件。
4. `FFmpegMerger` 用 `-c copy` 将两个中间文件合并为 `output.mp4`，再用 FFprobe 输出成品的轨道摘要。拆流与合并都不重编码。

2026-08-25 的 4K 样例使用了带音轨的 MP4。保留两份中间文件便于单独核对视频和音频，默认在拆流成功后删除临时源文件。

## 环境要求

- Windows 10/11
- Python 3.10+
- Chrome、Edge 或 Chromium
- `ffmpeg` 与 `ffprobe` 可从 `PATH` 访问

推荐在实验目录使用独立虚拟环境：

```powershell
cd experiments/douyin-hd-test
python -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install -r requirements.txt
```

Demo 会自动寻找系统 Chrome 或 Edge。如果本机都没有，可安装 Playwright 自带 Chromium：

```powershell
python -m playwright install chromium
```

## 运行

```powershell
python run.py "https://www.douyin.com/video/7653784649063524773"
```

默认的 `best` 模式依次比较画面像素总数、帧率、是否为 H.265 和码率。指定 `--quality` 时按视频高度筛选，`--fps` 匹配四舍五入后的整数帧率。以下示例中的“抖音URL”需替换为实际视频网页链接。

```powershell
# 超清 4K · 30fps
python run.py "抖音URL" --quality 2160 --fps 30

# 超清 2K · 60fps
python run.py "抖音URL" --quality 1440 --fps 60

# 高清 1080P；自动选择该分辨率的最高帧率
python run.py "抖音URL" --quality 1080
```

程序只接受网页实际存在的组合。例如网页只有 4K 30fps 时，指定 `--quality 2160 --fps 60` 会列出可用帧率并停止，不会静默下载 30fps 或降到 2K。

示例视频默认输出到实验目录下的以下位置。

```text
outputs/7653784649063524773/
├── video.mp4
├── audio.mp4
└── output.mp4
```

**重复运行可能覆盖同名文件。** 对比多组参数时，可以用 `--output-dir` 为每次运行指定独立目录，例如 `--output-dir .\outputs\2160p-30fps`。

如匿名浏览器遇到验证页，可传入本人有权使用的 Netscape 格式 Cookie 文件。Cookie 文件请放在仓库外。不要提交或分享 Cookie、带签名的媒体地址或未脱敏日志。

```powershell
python run.py "https://www.douyin.com/video/7653784649063524773" --cookies "D:\path\cookies.txt"
```

其他实用参数（完整列表见 `python run.py --help`）：

```text
--output-dir <目录>          指定输出目录
--browser-executable <路径> 指定 Chrome/Edge/Chromium
--headed                    显示浏览器，用于排查验证页
--timeout <秒>              网页解析超时，默认 45 秒，不限制整个任务的总耗时
--quality <画质>            best/2160/1440/1080/720/540
--fps <帧率>                例如 30 或 60；省略时自动选择最高帧率
--ffmpeg <路径>             指定 ffmpeg
--ffprobe <路径>            指定 ffprobe
--keep-source               合并流拆分后保留 .work/source.mp4
```

## 排障

- 找不到浏览器时先检查本机安装位置，可用 `--browser-executable` 指向可执行文件。页面长时间没有候选时，用 `--headed` 查看页面是否完成加载或要求验证。
- 指定画质或帧率不可用时，检查程序列出的组合，或省略筛选参数重新运行。实验没有通用 yt-dlp 回退。
- FFprobe 检查失败时，先确认两项媒体工具均可执行。签名地址可能已经失效，重新运行会从网页取得当前候选。若要检查合并流源文件，可在运行前加 `--keep-source`。

## 测试

运行不访问网络的单元测试：

```powershell
python -m unittest discover -s test -v
```

### 2026-08-25 实测记录

测试环境：Python 3.12.6、Playwright 1.62.0、Chrome 151、yt-dlp 2026.08.19、FFmpeg/FFprobe 6.1.1。

示例 URL 的网页播放器返回 13 个视频候选。最佳候选经 FFprobe 验证为：

- 视频：`media-video-hvc1`，`hevc/hvc1`，3840×2160，60fps。
- 音频：`media-audio-und-mp4a`，`aac/mp4a`，44.1kHz，双声道。

完整命令行流程已成功执行，实际生成 `video.mp4`、`audio.mp4` 与 `output.mp4`；最终文件再次经 FFprobe 验证为 3840×2160、60fps、HEVC/HVC1 视频加 AAC/MP4A 音频。整个过程使用 stream copy，没有重编码。

这说明网页高清解析路径可以取得该样例的 4K/60fps 资源。站点数据、风控和签名地址会变化，不能据此保证所有抖音链接始终提供 4K；最终能力取决于原视频是否有对应清晰度、网页返回结果、地区、Cookie 与网络环境。

## 实验建立时的项目结构分析（2026-08-25）

以下记录保留实验建立时的客户端技术栈和调用方式。当前 Android 界面已迁移至 Flutter，现行接入方式见下节。

- Windows：Python 3.10+、PySide6、SQLite；使用虚拟环境和 `pip install -r windows/requirements.txt`，直接运行 `windows/main.py`，目前没有 EXE/安装器构建。
- Android：Kotlin、Jetpack Compose、Gradle；使用 `android/build.bat assembleDebug` 或 `assembleRelease`，目标 JVM 17。
- Windows 的 yt-dlp：通过 Python API `yt_dlp.YoutubeDL(...).extract_info()` 调用。解析传 `download=False`，下载传 `download=True`；不调用外部 `yt-dlp.exe`。
- Android 的 yt-dlp：通过 youtubedl-android `YoutubeDLRequest` 与 `YoutubeDL.execute()` 调用。
- Windows 的 FFmpeg：由 yt-dlp 的合并、音频提取和字幕后处理器调用；程序允许从 `PATH` 或设置中的 FFmpeg 目录查找。
- Android 的 FFmpeg：使用 youtubedl-android 的 FFmpeg 模块并打包进 APK。

因此本实验选择 Python，放在仓库根目录 `experiments/douyin-hd-test/`，与两个生产客户端并列。提交 `6cf78f208e8c1afbbd2b1c04917428b5a06f3a55` 已在 `windows/core/douyin_resolver.py` 建立独立生产实现；当前仍没有生产代码依赖本实验目录。

## 生产接入状态与后续边界

### Windows 已完成的独立接入

- `6cf78f208e8c1afbbd2b1c04917428b5a06f3a55`：在 `windows/core/douyin_resolver.py` 建立生产解析器，接入 `VideoParser`、`DownloadWorker`、画质选择、Cookie 匿名重试、yt-dlp 下载和 FFmpeg 合并；网页路径失败时回退通用 yt-dlp。
- `22168df7cf07e712e9fcad079a9ae69e7b763d19`：增加解析取消、Playwright 等待检查、FFprobe 子进程终止、音频 `urlList`/`playApi` 与 `size` 字段兼容，并阻止取消后的旧结果回填 UI。
- Windows 生产实现只复用实验结论和数据结构思路，不导入 `experiments/douyin-hd-test/`；实验输出不进入生产队列、历史或配置。

### 仍然保留的架构边界

1. 通用 `VideoParser` 与 `DownloadWorker` 的 yt-dlp 路径继续存在，抖音网页高清是站点专用增强而不是全局替代。
2. Windows 在网页解析器报告失败时回退到通用 yt-dlp。网页解析成功后直接使用返回的候选，不会再请求 yt-dlp 比较两条路径的最高画质。
3. 实验目录继续用于独立复现候选选择、下载和无损合并，不承担生产兼容承诺。
4. Android 自 `97f2c3e` 起使用原生 `DouyinWebResolver` / `DOUYIN_WEB` 独立接入 WebView 播放器数据；10 月至 12 月陆续完善目标作品校验、桌面优先与移动分享页/yt-dlp 回退、隐藏 WebView 静音、空闲内核预热、分阶段耗时观测、桌面解析稳定性与脱敏诊断、极速优先（720p）与短链逐跳预检复用，以及按需 WebView 代理租约隔离、冷启动代理污染修复和静默验证空壳双采样提前重载（至 `6634ca4`）。当前 Flutter 界面通过 Kotlin 桥接使用该原生能力。

2026-08-30 的 Android `v1.6.0` 新增 Pager、历史交互、GIF 压缩和实况合成进度。Windows 随后在 `dfb8475` 将生产解析的 Cookie 顺序调整为匿名优先、失败后按需 Cookie 重试。各端最新实现见 [架构说明](../../docs/架构说明.md)，本实验代码仍保持独立。

站点数据、签名 URL、浏览器行为和风控会变化；实验样例与 Windows 生产接入都不能保证任意抖音链接始终提供指定画质或帧率。

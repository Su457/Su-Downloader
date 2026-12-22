# 抖音网页高清解析实验

独立的 Python 命令行实验，用于验证抖音桌面网页播放器的媒体候选、帧率选择与 FFmpeg 无损合并。实验输出不进入生产客户端的队列、历史或配置。Windows 的 Playwright 和 Android 的 WebView 各自独立实现，详见[架构说明](../../docs/架构说明.md)。

请只下载你有权保存的内容，并遵守平台条款、版权规定及所在地法律。

## 为什么不是只调用 yt-dlp

2026-08-25 对示例链接的实测结果：

- 匿名 yt-dlp 返回“需要新鲜 Cookie”。
- 带现有 Cookie 的 yt-dlp 可以解析，但当次只列出最高 1280×720、30fps 的普通合并流。
- 抖音桌面网页播放器运行后的 `bitRateList` 同时列出了 3840×2160、60fps、H.265 高清候选。

实验用 Playwright 读取网页播放器数据，以 FFprobe 校验候选。若网页只提供音视频合并流，则下载一次后通过 FFmpeg 无损拆流，便于分别验证视频和音频轨道。

## 环境要求

- Windows 10/11
- Python 3.10+
- Chrome、Edge 或 Chromium
- `ffmpeg` 与 `ffprobe` 可从 `PATH` 访问

推荐在实验目录使用独立虚拟环境：

```powershell
cd experiments/douyin-hd-test
python -m venv .venv
.venv\Scripts\Activate.ps1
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

默认使用智能模式：先选最高分辨率，再选该分辨率的最高帧率，然后优先 H.265 和更高码率。也可以明确选择“分辨率 + 帧率”：

```powershell
# 超清 4K · 30fps
python run.py "抖音URL" --quality 2160 --fps 30

# 超清 2K · 60fps
python run.py "抖音URL" --quality 1440 --fps 60

# 高清 1080P；自动选择该分辨率的最高帧率
python run.py "抖音URL" --quality 1080
```

程序只接受网页实际存在的组合。例如网页只有 4K 30fps 时，指定 `--quality 2160 --fps 60` 会列出可用帧率并停止，不会静默下载 30fps 或降到 2K。

默认输出到：

```text
outputs/7653784649063524773/
├── video.mp4
├── audio.mp4
└── output.mp4
```

如匿名浏览器遇到验证页，可传入 Netscape 格式 Cookie 文件：

```powershell
python run.py "https://www.douyin.com/video/7653784649063524773" --cookies "D:\path\cookies.txt"
```

其他实用参数（完整列表见 `python run.py --help`）：

```text
--output-dir <目录>          指定输出目录
--browser-executable <路径> 指定 Chrome/Edge/Chromium
--headed                    显示浏览器，用于排查验证页
--quality <画质>            best/2160/1440/1080/720/540
--fps <帧率>                例如 30 或 60；省略时自动选择最高帧率
--ffmpeg <路径>             指定 ffmpeg
--ffprobe <路径>            指定 ffprobe
--keep-source               保留临时网页源文件
```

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

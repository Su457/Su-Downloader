from __future__ import annotations

import argparse
import logging
from pathlib import Path

from .douyin_resolver import DouyinResolver, ResolverError
from .downloader import DownloadError, Downloader
from .ffmpeg_merger import FFmpegError, FFmpegMerger


logger = logging.getLogger("douyin_hd_test")
EXPERIMENT_DIR = Path(__file__).resolve().parents[2]


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="抖音网页高清解析、下载与无损合并实验")
    parser.add_argument("url", help="抖音视频网页 URL")
    parser.add_argument("--output-dir", type=Path, help="输出目录；默认 outputs/<视频ID>")
    parser.add_argument("--cookies", type=Path, help="可选 Netscape cookies.txt")
    parser.add_argument("--browser-executable", type=Path, help="可选 Chrome/Edge/Chromium 路径")
    parser.add_argument("--headed", action="store_true", help="显示浏览器窗口，用于排查验证页")
    parser.add_argument("--timeout", type=float, default=45.0, help="网页解析超时秒数")
    parser.add_argument(
        "--quality",
        choices=("best", "2160", "1440", "1080", "720", "540"),
        default="best",
        help="清晰度：best/2160/1440/1080/720/540；默认 best",
    )
    parser.add_argument(
        "--fps",
        type=int,
        help="指定帧率，例如 30 或 60；省略时选择所选清晰度的最高帧率",
    )
    parser.add_argument("--ffmpeg", default="ffmpeg", help="ffmpeg 程序或完整路径")
    parser.add_argument("--ffprobe", default="ffprobe", help="ffprobe 程序或完整路径")
    parser.add_argument("--keep-source", action="store_true", help="保留 .work/source.mp4")
    return parser


def main(argv: list[str] | None = None) -> int:
    logging.basicConfig(level=logging.INFO, format="%(message)s")
    args = build_parser().parse_args(argv)
    merger = FFmpegMerger(ffmpeg=args.ffmpeg, ffprobe=args.ffprobe)
    try:
        merger.ensure_available()
        resolver = DouyinResolver(
            cookies=args.cookies,
            browser_executable=args.browser_executable,
            headed=args.headed,
            timeout=args.timeout,
            ffprobe=args.ffprobe,
            quality=args.quality,
            fps=args.fps,
        )
        resolved = resolver.resolve(args.url)
        logger.info("[Douyin] 标题：%s", resolved.title)
        if resolved.author:
            logger.info("[Douyin] 作者：%s", resolved.author)
        logger.info("[Resolver] 共发现 %d 个网页视频候选", resolved.candidate_count)

        output_dir = (args.output_dir or EXPERIMENT_DIR / "outputs" / resolved.video_id).resolve()
        output_dir.mkdir(parents=True, exist_ok=True)
        video_path = output_dir / "video.mp4"
        audio_path = output_dir / "audio.mp4"
        output_path = output_dir / "output.mp4"
        downloader = Downloader(timeout=max(60.0, args.timeout))

        if resolved.uses_muxed_source:
            work_dir = output_dir / ".work"
            work_dir.mkdir(parents=True, exist_ok=True)
            source_path = work_dir / "source.mp4"
            downloader.download(
                resolved.video_stream,
                source_path,
                referer=resolved.webpage_url,
            )
            merger.demux(source_path, video_path, audio_path)
            if not args.keep_source:
                source_path.unlink(missing_ok=True)
                try:
                    work_dir.rmdir()
                except OSError:
                    pass
        else:
            downloader.download(
                resolved.video_stream,
                video_path,
                referer=resolved.webpage_url,
            )
            downloader.download(
                resolved.audio_stream,
                audio_path,
                referer=resolved.webpage_url,
            )

        merger.merge(video_path, audio_path, output_path)
        final_probe = merger.probe(output_path)
        logger.info("[Result] %s", merger.summarize_probe(final_probe))
        logger.info("[Result] 输出文件：%s", output_path)
        return 0
    except (ResolverError, DownloadError, FFmpegError, OSError) as exc:
        logger.error("[Error] %s", exc)
        return 1

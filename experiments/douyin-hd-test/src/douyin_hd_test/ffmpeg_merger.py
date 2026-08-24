from __future__ import annotations

import json
import logging
import shutil
import subprocess
from pathlib import Path
from typing import Any


logger = logging.getLogger("douyin_hd_test")


class FFmpegError(RuntimeError):
    pass


class FFmpegMerger:
    def __init__(self, *, ffmpeg: str | Path = "ffmpeg", ffprobe: str | Path = "ffprobe") -> None:
        self.ffmpeg = str(ffmpeg)
        self.ffprobe = str(ffprobe)

    def ensure_available(self) -> None:
        for executable in (self.ffmpeg, self.ffprobe):
            if Path(executable).is_file() or shutil.which(executable):
                continue
            raise FFmpegError(f"找不到 {executable}，请安装 FFmpeg 或传入对应路径")

    def demux(self, source: str | Path, video: str | Path, audio: str | Path) -> tuple[Path, Path]:
        source_path = Path(source).resolve()
        video_path = Path(video).resolve()
        audio_path = Path(audio).resolve()
        logger.info("[FFmpeg] 网页高清源同时包含视频和音频，开始无损拆分")
        self._run(
            [
                self.ffmpeg,
                "-y",
                "-hide_banner",
                "-loglevel",
                "error",
                "-i",
                str(source_path),
                "-map",
                "0:v:0",
                "-c:v",
                "copy",
                "-an",
                str(video_path),
            ]
        )
        self._run(
            [
                self.ffmpeg,
                "-y",
                "-hide_banner",
                "-loglevel",
                "error",
                "-i",
                str(source_path),
                "-map",
                "0:a:0",
                "-c:a",
                "copy",
                "-vn",
                str(audio_path),
            ]
        )
        logger.info("[FFmpeg] 已生成 video.mp4 与 audio.mp4")
        return video_path, audio_path

    def merge(self, video: str | Path, audio: str | Path, output: str | Path) -> Path:
        video_path = Path(video).resolve()
        audio_path = Path(audio).resolve()
        output_path = Path(output).resolve()
        logger.info("[FFmpeg] 执行：ffmpeg -i video.mp4 -i audio.mp4 -c copy output.mp4")
        self._run(
            [
                self.ffmpeg,
                "-y",
                "-hide_banner",
                "-loglevel",
                "error",
                "-i",
                str(video_path),
                "-i",
                str(audio_path),
                "-c",
                "copy",
                str(output_path),
            ]
        )
        logger.info("[FFmpeg] 合并完成：%s", output_path)
        return output_path

    def probe(self, media: str | Path) -> dict[str, Any]:
        result = self._run(
            [
                self.ffprobe,
                "-v",
                "error",
                "-show_entries",
                (
                    "format=duration,size:stream=index,codec_name,codec_tag_string,codec_type,"
                    "width,height,r_frame_rate,avg_frame_rate,sample_rate,channels"
                ),
                "-of",
                "json",
                str(Path(media).resolve()),
            ]
        )
        try:
            return json.loads(result.stdout)
        except json.JSONDecodeError as exc:
            raise FFmpegError("ffprobe 返回了无效 JSON") from exc

    @staticmethod
    def summarize_probe(probe: dict[str, Any]) -> str:
        parts: list[str] = []
        for stream in probe.get("streams", []):
            codec = str(stream.get("codec_name") or "?")
            tag = str(stream.get("codec_tag_string") or "?")
            if stream.get("codec_type") == "video":
                parts.append(
                    f"video={codec}/{tag} {stream.get('width')}x{stream.get('height')} "
                    f"fps={stream.get('avg_frame_rate') or stream.get('r_frame_rate')}"
                )
            elif stream.get("codec_type") == "audio":
                parts.append(
                    f"audio={codec}/{tag} {stream.get('sample_rate')}Hz "
                    f"channels={stream.get('channels')}"
                )
        return ", ".join(parts)

    @staticmethod
    def _run(command: list[str]) -> subprocess.CompletedProcess[str]:
        try:
            result = subprocess.run(
                command,
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                check=False,
            )
        except FileNotFoundError as exc:
            raise FFmpegError(f"找不到命令：{command[0]}") from exc
        if result.returncode != 0:
            detail = result.stderr.strip() or result.stdout.strip() or "未知错误"
            raise FFmpegError(f"{command[0]} 执行失败：{detail}")
        return result

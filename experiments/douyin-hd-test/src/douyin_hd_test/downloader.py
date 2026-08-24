from __future__ import annotations

import logging
import os
import time
import urllib.error
import urllib.request
from pathlib import Path

from .douyin_resolver import USER_AGENT
from .models import MediaStream


logger = logging.getLogger("douyin_hd_test")


class DownloadError(RuntimeError):
    pass


class Downloader:
    def __init__(self, *, timeout: float = 60.0, chunk_size: int = 1024 * 1024) -> None:
        self.timeout = timeout
        self.chunk_size = chunk_size

    def download(self, stream: MediaStream, destination: str | Path, *, referer: str) -> Path:
        target = Path(destination).expanduser().resolve()
        target.parent.mkdir(parents=True, exist_ok=True)
        errors: list[str] = []
        for index, url in enumerate(stream.urls, start=1):
            try:
                return self._download_url(
                    url,
                    target,
                    referer=referer,
                    expected_size=stream.filesize,
                    label=stream.label,
                )
            except DownloadError as exc:
                errors.append(str(exc))
                logger.warning(
                    "[Download] 地址 %d/%d 失败，尝试备用地址",
                    index,
                    len(stream.urls),
                )
        raise DownloadError("所有下载地址均失败：" + "；".join(errors))

    def _download_url(
        self,
        url: str,
        target: Path,
        *,
        referer: str,
        expected_size: int | None,
        label: str,
    ) -> Path:
        part = target.with_name(f"{target.name}.part")
        request = urllib.request.Request(
            url,
            headers={
                "User-Agent": USER_AGENT,
                "Referer": referer,
                "Accept": "*/*",
            },
        )
        logger.info("[Download] 开始下载 %s -> %s", label, target.name)
        downloaded = 0
        last_log_at = 0.0
        last_percent = -1
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response, part.open("wb") as output:
                total = int(response.headers.get("Content-Length") or expected_size or 0)
                while True:
                    chunk = response.read(self.chunk_size)
                    if not chunk:
                        break
                    output.write(chunk)
                    downloaded += len(chunk)
                    now = time.monotonic()
                    percent = int(downloaded * 100 / total) if total else -1
                    should_log = (
                        downloaded == total
                        or now - last_log_at >= 1.0
                        or (percent >= 0 and percent >= last_percent + 10)
                    )
                    if should_log:
                        if total:
                            logger.info(
                                "[Download] %s：%5.1f%% (%s / %s)",
                                label,
                                downloaded * 100 / total,
                                _human_bytes(downloaded),
                                _human_bytes(total),
                            )
                        else:
                            logger.info("[Download] %s：%s", label, _human_bytes(downloaded))
                        last_log_at = now
                        last_percent = percent
            if downloaded <= 0:
                raise DownloadError("服务器返回了空文件")
            os.replace(part, target)
        except (OSError, urllib.error.URLError) as exc:
            try:
                part.unlink(missing_ok=True)
            except OSError:
                pass
            raise DownloadError(str(exc)) from exc
        logger.info("[Download] 下载完成：%s (%s)", target.name, _human_bytes(downloaded))
        return target


def _human_bytes(value: int) -> str:
    size = float(value)
    for unit in ("B", "KB", "MB", "GB"):
        if size < 1024 or unit == "GB":
            return f"{size:.0f} {unit}" if unit == "B" else f"{size:.1f} {unit}"
        size /= 1024
    return f"{value} B"

from __future__ import annotations

import copy
import logging
import threading
import time
from pathlib import Path
from typing import Any

from PySide6.QtCore import QObject, Signal, Slot

from core.formatter import build_ydl_options, clean_ydl_error, cleanup_task_temp_directory
from core.models import DownloadTask


logger = logging.getLogger("su_downloader")


class DownloadCancelled(Exception):
    pass


class DownloadWorker(QObject):
    progress = Signal(str, dict)
    status_changed = Signal(str, str)
    finished = Signal(str, dict)
    failed = Signal(str, str)
    cancelled = Signal(str)

    def __init__(self, task: DownloadTask, config: dict[str, Any]) -> None:
        super().__init__()
        self.task = task
        self.config = config
        self._paused = threading.Event()
        self._cancelled = threading.Event()
        self._pause_announced = False
        self._stream_order: list[str] = []
        self._stream_downloaded: dict[str, int] = {}
        self._stream_totals: dict[str, int] = {}
        self._last_progress = 0.0
        self._last_progress_emit = 0.0

    def pause(self) -> None:
        self._paused.set()

    def resume(self) -> None:
        self._paused.clear()
        self._pause_announced = False

    def cancel(self) -> None:
        self._cancelled.set()
        self._paused.clear()

    def _check_control(self) -> None:
        if self._cancelled.is_set():
            raise DownloadCancelled("任务已取消")
        while self._paused.is_set():
            if not self._pause_announced:
                self.status_changed.emit(self.task.task_id, "paused")
                self._pause_announced = True
            if self._cancelled.wait(0.2):
                raise DownloadCancelled("任务已取消")
        if self._pause_announced:
            self._pause_announced = False
            self.status_changed.emit(self.task.task_id, "downloading")

    def _progress_hook(self, data: dict[str, Any]) -> None:
        self._check_control()
        status = data.get("status")
        if status not in {"downloading", "finished"}:
            return

        info = data.get("info_dict") or {}
        key = str(info.get("format_id") or data.get("filename") or "default")
        if key not in self._stream_order:
            self._stream_order.append(key)

        downloaded = int(data.get("downloaded_bytes") or 0)
        total = int(data.get("total_bytes") or data.get("total_bytes_estimate") or 0)
        self._stream_downloaded[key] = max(self._stream_downloaded.get(key, 0), downloaded)
        self._stream_totals[key] = max(self._stream_totals.get(key, 0), total, downloaded)

        raw_percent = downloaded * 100 / total if total else 0.0
        single_stream = self.task.download_type in {"audio", "mp3"} or (
            info.get("vcodec") not in {None, "none"}
            and info.get("acodec") not in {None, "none"}
        )
        stream_index = self._stream_order.index(key)
        if single_stream:
            percent = raw_percent
        else:
            # yt-dlp downloads separate streams sequentially; weight each
            # completed stream equally, assuming at least video + audio.
            denominator = max(2, stream_index + 1)
            percent = min(99.5, (stream_index * 100 + raw_percent) / denominator)
        if status == "finished" and (single_stream or stream_index >= 1):
            percent = 99.5
        percent = max(self._last_progress, min(99.5, percent))
        self._last_progress = percent

        aggregate_downloaded = sum(self._stream_downloaded.values())
        aggregate_total = sum(self._stream_totals.values())
        is_ready_to_process = status == "finished" and (single_stream or stream_index >= 1)
        display_status = "processing" if is_ready_to_process else "downloading"
        if is_ready_to_process:
            self.status_changed.emit(self.task.task_id, "processing")

        now = time.monotonic()
        force_emit = status == "finished"
        if not force_emit and now - self._last_progress_emit < 0.1:
            return
        self._last_progress_emit = now
        self.progress.emit(
            self.task.task_id,
            {
                "progress": percent,
                "downloaded_bytes": aggregate_downloaded,
                "total_bytes": aggregate_total,
                "speed": 0.0 if status == "finished" else float(data.get("speed") or 0),
                "eta": 0 if is_ready_to_process else data.get("eta"),
                "status": display_status,
            },
        )

    def _postprocessor_hook(self, data: dict[str, Any]) -> None:
        self._check_control()
        if data.get("status") == "started":
            self.status_changed.emit(self.task.task_id, "processing")

    def _douyin_hd_source(self) -> dict[str, Any] | None:
        source = self.task.info.get("douyin_hd_source")
        if isinstance(source, dict) and source.get("formats"):
            return copy.deepcopy(source)
        if str(self.task.site).lower() != "douyinweb":
            return None

        # Pending tasks intentionally omit the bulky parse payload. Re-resolve
        # after an application restart so they can still use the HD web path.
        try:
            from core.douyin_resolver import DouyinResolver, ResolverError

            return DouyinResolver(self.config).resolve(self.task.url).as_ydl_info()
        except ResolverError as exc:
            logger.warning("[Resolver] 无法刷新抖音网页高清地址，回退 yt-dlp：%s", exc)
            return None

    @Slot()
    def run(self) -> None:
        try:
            import yt_dlp
        except ImportError:
            self.failed.emit(self.task.task_id, "缺少 yt-dlp，请先运行 pip install -r requirements.txt")
            return

        try:
            self.status_changed.emit(self.task.task_id, "downloading")
            logger.info("开始下载：%s (%s)", self.task.title, self.task.url)
            options = build_ydl_options(
                self.task, self.config, self._progress_hook, self._postprocessor_hook
            )
            with yt_dlp.YoutubeDL(options) as ydl:
                douyin_source = self._douyin_hd_source()
                if douyin_source is not None:
                    logger.info("[Download] 使用抖音网页高清音视频流")
                    info = ydl.process_ie_result(douyin_source, download=True)
                else:
                    info = ydl.extract_info(self.task.url, download=True)
                self._check_control()
                prepared = Path(ydl.prepare_filename(info))
            self.progress.emit(
                self.task.task_id,
                {
                    "progress": 100.0,
                    "downloaded_bytes": sum(self._stream_downloaded.values()),
                    "total_bytes": sum(self._stream_totals.values()),
                    "speed": 0.0,
                    "eta": 0,
                    "status": "processing",
                },
            )
            result_path = self._find_result_path(prepared)
            cleanup_task_temp_directory(self.task)
            logger.info("下载完成：%s -> %s", self.task.title, result_path)
            self.finished.emit(
                self.task.task_id,
                {
                    "result_path": str(result_path),
                    "total_bytes": result_path.stat().st_size if result_path.exists() else 0,
                }
            )
        except DownloadCancelled:
            logger.info("任务已取消：%s", self.task.title)
            self.cancelled.emit(self.task.task_id)
        except Exception as exc:  # yt-dlp exposes many extractor-specific exceptions
            if self._cancelled.is_set():
                logger.info("任务已取消：%s", self.task.title)
                self.cancelled.emit(self.task.task_id)
            else:
                message = clean_ydl_error(exc) or exc.__class__.__name__
                logger.error("下载失败：%s (%s)", self.task.title, message)
                self.failed.emit(self.task.task_id, message)

    def _find_result_path(self, prepared: Path) -> Path:
        desired_suffix = f".{self.task.file_format.lower()}"
        converted = prepared.with_suffix(desired_suffix)
        if converted.exists():
            return converted
        if prepared.exists():
            return prepared
        parent = prepared.parent
        candidates = sorted(
            parent.glob(f"{prepared.stem}.*"),
            key=lambda path: path.stat().st_mtime if path.exists() else 0,
            reverse=True,
        )
        return candidates[0] if candidates else converted

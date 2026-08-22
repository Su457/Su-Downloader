from __future__ import annotations

import json
import logging
from collections import OrderedDict
from pathlib import Path
from typing import Any

from PySide6.QtCore import QObject, QThread, Signal

from core.downloader import DownloadWorker
from core.formatter import cleanup_task_artifacts, safe_filename
from core.gallery import GalleryDownloadWorker
from core.models import ACTIVE_STATUSES, RUNNING_STATUSES, TERMINAL_STATUSES, DownloadTask
from database.database import HistoryDatabase


logger = logging.getLogger("su_downloader")

PERSISTENT_TASK_FIELDS = (
    "url",
    "title",
    "output_dir",
    "filename",
    "download_type",
    "quality",
    "file_format",
    "subtitle_download",
    "subtitle_embed",
    "subtitle_languages",
    "site",
    "thumbnail",
    "conflict_action",
    "webm_native",
    "image_count",
)


class QueueManager(QObject):
    task_added = Signal(dict)
    task_updated = Signal(dict)
    task_removed = Signal(str)
    cleanup_failed = Signal(str)
    queue_idle = Signal()

    def __init__(
        self,
        config_provider,
        database: HistoryDatabase,
        max_concurrent: int = 2,
        parent: QObject | None = None,
    ) -> None:
        super().__init__(parent)
        self.config_provider = config_provider
        self.database = database
        self.max_concurrent = max(1, max_concurrent)
        self.tasks: OrderedDict[str, DownloadTask] = OrderedDict()
        self._active: dict[str, tuple[QThread, DownloadWorker]] = {}
        self._remove_after_stop: set[str] = set()

    def add_task(self, task: DownloadTask) -> str:
        self.tasks[task.task_id] = task
        self.task_added.emit(task.as_dict())
        self._start_available()
        return task.task_id

    def task(self, task_id: str) -> DownloadTask | None:
        return self.tasks.get(task_id)

    def has_active_workers(self) -> bool:
        """Whether any download thread is still running."""
        return any(thread.isRunning() for thread, _worker in self._active.values())

    def clear_finished(self) -> None:
        """Drop terminal tasks from the list, keeping files and history rows."""
        for task_id, task in list(self.tasks.items()):
            if task.status in TERMINAL_STATUSES:
                del self.tasks[task_id]
                self.task_removed.emit(task_id)

    def set_max_concurrent(self, value: int) -> None:
        self.max_concurrent = max(1, value)
        self._start_available()

    def _start_available(self) -> None:
        if len(self._active) >= self.max_concurrent:
            return
        for task in self.tasks.values():
            if len(self._active) >= self.max_concurrent:
                break
            if task.status == "queued":
                self._start(task)
        if not self._active and not any(task.status == "queued" for task in self.tasks.values()):
            self.queue_idle.emit()

    def _start(self, task: DownloadTask) -> None:
        self._ensure_unique_filename(task)
        task.status = "starting"
        task.error = ""
        self.task_updated.emit(task.as_dict())
        thread = QThread(self)
        if task.download_type == "gallery":
            worker = GalleryDownloadWorker(task, self.config_provider())
        else:
            worker = DownloadWorker(task, self.config_provider())
        worker.moveToThread(thread)
        thread.started.connect(worker.run)
        worker.progress.connect(self._on_progress)
        worker.status_changed.connect(self._on_status)
        worker.finished.connect(self._on_finished)
        worker.failed.connect(self._on_failed)
        worker.cancelled.connect(self._on_cancelled)
        worker.finished.connect(worker.deleteLater)
        worker.failed.connect(worker.deleteLater)
        worker.cancelled.connect(worker.deleteLater)
        thread.finished.connect(thread.deleteLater)
        self._active[task.task_id] = (thread, worker)
        thread.start()

    @staticmethod
    def _task_target_path(task: DownloadTask) -> Path:
        directory = Path(task.output_dir).expanduser().resolve()
        if task.download_type == "gallery":
            return directory / task.filename
        return directory / f"{task.filename}.{task.file_format}"

    def _ensure_unique_filename(self, task: DownloadTask) -> None:
        if task.conflict_action != "rename" or "%(" in task.filename:
            return
        base = safe_filename(task.filename)
        reserved = {
            self._task_target_path(other)
            for other in self.tasks.values()
            if other.task_id != task.task_id
            and other.status in ACTIVE_STATUSES
        }
        index = 1
        task.filename = base
        target = self._task_target_path(task)
        while target.exists() or target in reserved:
            task.filename = f"{base}({index})"
            index += 1
            target = self._task_target_path(task)

    def _on_progress(self, task_id: str, values: dict[str, Any]) -> None:
        task = self.tasks.get(task_id)
        if not task:
            return
        for key in ("progress", "downloaded_bytes", "total_bytes", "speed", "eta", "status"):
            if key in values:
                setattr(task, key, values[key])
        self.task_updated.emit(task.as_dict())

    def _on_status(self, task_id: str, status: str) -> None:
        task = self.tasks.get(task_id)
        if task:
            task.status = status
            self.task_updated.emit(task.as_dict())

    def _on_finished(self, task_id: str, result: dict[str, Any]) -> None:
        task = self.tasks.get(task_id)
        if task:
            task.status = "completed"
            task.progress = 100.0
            task.speed = 0.0
            task.eta = 0
            task.result_path = result.get("result_path", "")
            task.total_bytes = int(result.get("total_bytes") or task.total_bytes)
            task.downloaded_bytes = task.total_bytes
            if result.get("image_count"):
                task.image_count = int(result["image_count"])
            self.task_updated.emit(task.as_dict())
            self.database.add_record(task.as_dict())
            task.info = {}
        self._finish_worker(task_id)

    def _on_failed(self, task_id: str, error: str) -> None:
        task = self.tasks.get(task_id)
        if task:
            task.status = "failed"
            task.error = error
            task.speed = 0.0
            self.task_updated.emit(task.as_dict())
            self.database.add_record(task.as_dict())
            task.info = {}
        self._finish_worker(task_id)

    def _on_cancelled(self, task_id: str) -> None:
        task = self.tasks.get(task_id)
        if task:
            task.status = "cancelled"
            task.speed = 0.0
            self.task_updated.emit(task.as_dict())
            self.database.add_record(task.as_dict())
            task.info = {}
        self._finish_worker(task_id)

    def _finish_worker(self, task_id: str) -> None:
        active = self._active.pop(task_id, None)
        if active:
            active[0].quit()
        if task_id in self._remove_after_stop:
            self._remove_after_stop.discard(task_id)
            task = self.tasks.pop(task_id, None)
            if task:
                self._cleanup_removed_task(task)
                self.task_removed.emit(task_id)
        self._start_available()

    def pause(self, task_id: str) -> None:
        active = self._active.get(task_id)
        task = self.tasks.get(task_id)
        if active and task and task.status in {"starting", "downloading"}:
            active[1].pause()
            task.status = "paused"
            self.task_updated.emit(task.as_dict())

    def resume(self, task_id: str) -> None:
        active = self._active.get(task_id)
        task = self.tasks.get(task_id)
        if active and task and task.status == "paused":
            active[1].resume()
            task.status = "downloading"
            self.task_updated.emit(task.as_dict())

    def cancel(self, task_id: str) -> None:
        active = self._active.get(task_id)
        task = self.tasks.get(task_id)
        if active and task:
            active[1].cancel()
            task.status = "cancelling"
            self.task_updated.emit(task.as_dict())
        elif task and task.status == "queued":
            task.status = "cancelled"
            self.task_updated.emit(task.as_dict())
            self.database.add_record(task.as_dict())
            task.info = {}

    def retry(self, task_id: str) -> None:
        task = self.tasks.get(task_id)
        if task and task.status in {"failed", "cancelled", "completed"}:
            task.status = "queued"
            task.progress = 0.0
            task.speed = 0.0
            task.eta = None
            task.downloaded_bytes = 0
            task.total_bytes = 0
            task.result_path = ""
            task.error = ""
            self.task_updated.emit(task.as_dict())
            self._start_available()

    def remove(self, task_id: str) -> None:
        if task_id in self._active:
            self._remove_after_stop.add(task_id)
            self.cancel(task_id)
            return
        task = self.tasks.pop(task_id, None)
        if task:
            self._cleanup_removed_task(task)
            self.task_removed.emit(task_id)

    def _cleanup_removed_task(self, task: DownloadTask) -> None:
        has_same_active_output = any(
            other.task_id != task.task_id
            and other.task_id in self._active
            and Path(other.output_dir).expanduser().resolve()
            == Path(task.output_dir).expanduser().resolve()
            and other.filename == task.filename
            for other in self.tasks.values()
        )
        errors = cleanup_task_artifacts(task, include_legacy=not has_same_active_output)
        self.database.delete_task(task.task_id)
        if errors:
            self.cleanup_failed.emit(
                "任务已从列表移除，但部分文件无法清理：\n" + "\n".join(errors[:3])
            )

    def shutdown(self) -> None:
        active_items = list(self._active.values())
        for _thread, worker in active_items:
            worker.cancel()
        for thread, _worker in active_items:
            thread.quit()
            thread.wait(3000)

    def _pending_path(self) -> Path:
        return Path(self.database.path).parent / "pending_tasks.json"

    def persist_pending(self) -> None:
        """Save unfinished tasks so the queue can be restored on next launch."""
        pending = [
            {field: task.as_dict()[field] for field in PERSISTENT_TASK_FIELDS}
            for task in self.tasks.values()
            if task.status in RUNNING_STATUSES
        ]
        try:
            if pending:
                self._pending_path().write_text(
                    json.dumps(pending, ensure_ascii=False, indent=2), encoding="utf-8"
                )
            else:
                self._pending_path().unlink(missing_ok=True)
            logger.info("已保存 %d 个未完成任务", len(pending))
        except OSError as exc:
            logger.warning("保存未完成任务失败：%s", exc)

    def restore_pending(self) -> int:
        """Re-enqueue tasks persisted by a previous session; returns the count."""
        path = self._pending_path()
        if not path.exists():
            return 0
        try:
            entries = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            logger.warning("读取未完成任务失败：%s", exc)
            entries = []
        try:
            path.unlink()
        except OSError:
            pass
        if not isinstance(entries, list):
            return 0

        valid_fields = DownloadTask.__dataclass_fields__
        count = 0
        for entry in entries:
            if not isinstance(entry, dict):
                continue
            data = {
                key: value
                for key, value in entry.items()
                if key in valid_fields and value is not None
            }
            if not all(data.get(field) for field in ("url", "title", "output_dir", "filename")):
                continue
            self.add_task(DownloadTask(**data))
            count += 1
        if count:
            logger.info("已恢复 %d 个未完成任务", count)
        return count

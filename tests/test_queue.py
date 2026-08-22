from __future__ import annotations

import json
import sys
from pathlib import Path
from types import SimpleNamespace

from PySide6.QtCore import QCoreApplication, QEventLoop, QTimer

from core.models import DownloadTask
from core.queue_manager import QueueManager
from database.database import HistoryDatabase


class FakeYoutubeDL:
    def __init__(self, options: dict) -> None:
        self.options = options

    def __enter__(self):
        return self

    def __exit__(self, *_args) -> None:
        return None

    def extract_info(self, _url: str, download: bool) -> dict:
        assert download is True
        for hook in self.options["progress_hooks"]:
            hook(
                {
                    "status": "downloading",
                    "downloaded_bytes": 50,
                    "total_bytes": 100,
                    "speed": 10,
                    "eta": 5,
                }
            )
            hook({"status": "finished", "downloaded_bytes": 100, "total_bytes": 100})
        return {"id": "fake", "title": "Fake", "ext": "mp4"}

    def prepare_filename(self, _info: dict) -> str:
        return str(Path(self.options["outtmpl"].replace("%(ext)s", "mp4")))


def test_queue_runs_worker_off_main_thread(monkeypatch, tmp_path: Path) -> None:
    app = QCoreApplication.instance() or QCoreApplication([])
    monkeypatch.setitem(sys.modules, "yt_dlp", SimpleNamespace(YoutubeDL=FakeYoutubeDL))
    database = HistoryDatabase(Path(":memory:"))
    queue = QueueManager(lambda: {"download": {"retries": 1}}, database, max_concurrent=1)
    loop = QEventLoop()
    queue.queue_idle.connect(loop.quit)
    task = DownloadTask(
        url="https://example.com/video",
        title="Fake",
        output_dir=str(tmp_path),
        filename="fake",
    )
    queue.add_task(task)
    QTimer.singleShot(3000, loop.quit)
    loop.exec()
    app.processEvents()
    queue.shutdown()
    assert task.status == "completed"
    assert database.search()[0]["title"] == "Fake"
    database.close()


def test_persist_pending_and_clear_finished(tmp_path: Path) -> None:
    QCoreApplication.instance() or QCoreApplication([])
    database = HistoryDatabase(tmp_path / "history.db")
    queue = QueueManager(lambda: {"download": {"retries": 1}}, database, max_concurrent=1)

    done = DownloadTask(
        url="https://example.com/a",
        title="A",
        output_dir=str(tmp_path),
        filename="a",
    )
    done.status = "completed"
    queue.tasks[done.task_id] = done  # bypass add_task to avoid spawning a thread
    pending = DownloadTask(
        url="https://example.com/b",
        title="B",
        output_dir=str(tmp_path),
        filename="b",
    )
    queue.tasks[pending.task_id] = pending

    queue.persist_pending()
    saved = json.loads((tmp_path / "pending_tasks.json").read_text(encoding="utf-8"))
    assert [entry["url"] for entry in saved] == ["https://example.com/b"]

    removed: list[str] = []
    queue.task_removed.connect(removed.append)
    queue.clear_finished()
    assert done.task_id not in queue.tasks
    assert pending.task_id in queue.tasks
    assert removed == [done.task_id]
    database.close()

from __future__ import annotations

import json
import sqlite3
from datetime import datetime
from pathlib import Path
from threading import RLock
from typing import Any


class HistoryDatabase:
    def __init__(self, path: Path) -> None:
        self.path = path
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = RLock()
        self._connection = sqlite3.connect(self.path, check_same_thread=False)
        self._connection.row_factory = sqlite3.Row
        with self._lock:
            self._connection.execute("PRAGMA journal_mode=WAL")
            self._connection.execute("PRAGMA foreign_keys=ON")
        self._create_schema()

    def _create_schema(self) -> None:
        with self._lock, self._connection:
            self._connection.execute(
                """
                CREATE TABLE IF NOT EXISTS downloads (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    task_id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    url TEXT NOT NULL,
                    save_path TEXT NOT NULL DEFAULT '',
                    file_size INTEGER NOT NULL DEFAULT 0,
                    download_time TEXT NOT NULL,
                    status TEXT NOT NULL,
                    site TEXT NOT NULL DEFAULT 'Other',
                    thumbnail TEXT NOT NULL DEFAULT '',
                    options_json TEXT NOT NULL DEFAULT '{}',
                    error TEXT NOT NULL DEFAULT ''
                )
                """
            )
            self._connection.execute(
                "CREATE INDEX IF NOT EXISTS idx_downloads_time ON downloads(download_time DESC)"
            )
            self._connection.execute(
                "CREATE INDEX IF NOT EXISTS idx_downloads_title ON downloads(title)"
            )

    def add_record(self, task: dict[str, Any]) -> int:
        """Insert a history row, replacing any earlier row of the same task.

        Tasks can finish more than once per session (retry), so keeping one
        row per task_id prevents duplicate history entries.
        """
        options = {
            key: task.get(key)
            for key in (
                "download_type",
                "quality",
                "file_format",
                "subtitle_download",
                "subtitle_embed",
                "subtitle_languages",
                "filename",
                "output_dir",
                "image_count",
            )
        }
        with self._lock, self._connection:
            self._connection.execute(
                "DELETE FROM downloads WHERE task_id = ?", (task.get("task_id", ""),)
            )
            cursor = self._connection.execute(
                """
                INSERT INTO downloads (
                    task_id, title, url, save_path, file_size, download_time,
                    status, site, thumbnail, options_json, error
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    task.get("task_id", ""),
                    task.get("title", "未命名"),
                    task.get("url", ""),
                    task.get("result_path") or task.get("output_dir", ""),
                    int(task.get("total_bytes") or task.get("downloaded_bytes") or 0),
                    datetime.now().isoformat(timespec="seconds"),
                    task.get("status", "unknown"),
                    task.get("site", "Other"),
                    task.get("thumbnail", ""),
                    json.dumps(options, ensure_ascii=False),
                    task.get("error", ""),
                ),
            )
            return int(cursor.lastrowid)

    def search(self, keyword: str = "", limit: int = 500) -> list[dict[str, Any]]:
        with self._lock:
            if keyword.strip():
                term = f"%{keyword.strip()}%"
                rows = self._connection.execute(
                    """
                    SELECT * FROM downloads
                    WHERE title LIKE ? OR url LIKE ? OR save_path LIKE ?
                    ORDER BY id DESC LIMIT ?
                    """,
                    (term, term, term, limit),
                ).fetchall()
            else:
                rows = self._connection.execute(
                    "SELECT * FROM downloads ORDER BY id DESC LIMIT ?", (limit,)
                ).fetchall()
        return [dict(row) for row in rows]

    def get(self, record_id: int) -> dict[str, Any] | None:
        with self._lock:
            row = self._connection.execute(
                "SELECT * FROM downloads WHERE id = ?", (record_id,)
            ).fetchone()
        return dict(row) if row else None

    def delete(self, record_id: int) -> None:
        with self._lock, self._connection:
            self._connection.execute("DELETE FROM downloads WHERE id = ?", (record_id,))

    def delete_task(self, task_id: str) -> None:
        with self._lock, self._connection:
            self._connection.execute("DELETE FROM downloads WHERE task_id = ?", (task_id,))

    def close(self) -> None:
        with self._lock:
            self._connection.close()

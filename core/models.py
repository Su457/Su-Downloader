from __future__ import annotations

from dataclasses import dataclass, field, fields
from datetime import datetime
from pathlib import Path
from typing import Any
from uuid import uuid4


TERMINAL_STATUSES = frozenset({"completed", "failed", "cancelled"})
ACTIVE_STATUSES = frozenset({"starting", "downloading", "paused", "processing"})
RUNNING_STATUSES = frozenset(ACTIVE_STATUSES | {"queued", "cancelling"})


@dataclass(slots=True)
class DownloadTask:
    url: str
    title: str
    output_dir: str
    filename: str
    download_type: str = "video"
    quality: str = "best"
    file_format: str = "mp4"
    subtitle_download: bool = False
    subtitle_embed: bool = False
    subtitle_languages: list[str] = field(default_factory=lambda: ["zh-Hans", "en"])
    site: str = "Other"
    thumbnail: str = ""
    info: dict[str, Any] = field(default_factory=dict)
    webm_native: bool | None = None
    conflict_action: str = "rename"
    image_count: int = 0
    task_id: str = field(default_factory=lambda: uuid4().hex)
    status: str = "queued"
    progress: float = 0.0
    speed: float = 0.0
    eta: int | None = None
    downloaded_bytes: int = 0
    total_bytes: int = 0
    created_at: str = field(default_factory=lambda: datetime.now().isoformat(timespec="seconds"))
    result_path: str = ""
    error: str = ""

    def as_dict(self, include_info: bool = False) -> dict[str, Any]:
        result = {
            item.name: getattr(self, item.name)
            for item in fields(self)
            if include_info or item.name != "info"
        }
        result["subtitle_languages"] = list(self.subtitle_languages)
        if include_info:
            result["info"] = dict(self.info)
        return result

    @property
    def output_path(self) -> Path:
        return Path(self.output_dir) / f"{self.filename}.{self.file_format}"

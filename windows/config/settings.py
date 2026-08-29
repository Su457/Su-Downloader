from __future__ import annotations

import copy
import json
import os
from pathlib import Path
from threading import RLock
from typing import Any


PROJECT_ROOT = Path(__file__).resolve().parent.parent

DEFAULT_CONFIG: dict[str, Any] = {
    "download": {
        "default_directory": "downloads",
        "default_quality": "best",
        "default_format": "mp4",
        "max_concurrent": 2,
        "retries": 3,
        "auto_classify": False,
        "conflict_action": "rename",
        "rate_limit": "",
    },
    "subtitles": {"download": False, "embed": False, "language": "zh-Hans,en"},
    "network": {
        "proxy_enabled": False,
        "proxy_type": "http",
        "proxy_url": "",
        "cookies_from_browser": "",
        "cookie_file": "",
    },
    "appearance": {"theme_mode": "system"},
    "advanced": {"yt_dlp_args": "", "ffmpeg_location": ""},
}


def _deep_merge(base: dict[str, Any], override: dict[str, Any]) -> dict[str, Any]:
    result = copy.deepcopy(base)
    for key, value in override.items():
        if isinstance(value, dict) and isinstance(result.get(key), dict):
            result[key] = _deep_merge(result[key], value)
        else:
            result[key] = value
    return result


class ConfigManager:
    """Thread-safe JSON-backed application settings."""

    def __init__(self, path: Path | None = None) -> None:
        self.path = path or PROJECT_ROOT / "config" / "config.json"
        self._lock = RLock()
        self._data: dict[str, Any] = {}
        self.load()

    def load(self) -> dict[str, Any]:
        with self._lock:
            try:
                loaded = json.loads(self.path.read_text(encoding="utf-8"))
                if not isinstance(loaded, dict):
                    raise ValueError("配置文件根节点必须是对象")
            except (OSError, json.JSONDecodeError, ValueError):
                loaded = {}
            self._data = _deep_merge(DEFAULT_CONFIG, loaded)
            return copy.deepcopy(self._data)

    def save(self) -> None:
        with self._lock:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            temp_path = self.path.with_suffix(".json.tmp")
            temp_path.write_text(
                json.dumps(self._data, ensure_ascii=False, indent=2), encoding="utf-8"
            )
            os.replace(temp_path, self.path)

    def get(self, dotted_key: str, default: Any = None) -> Any:
        with self._lock:
            current: Any = self._data
            for part in dotted_key.split("."):
                if not isinstance(current, dict) or part not in current:
                    return default
                current = current[part]
            return copy.deepcopy(current)

    def set(self, dotted_key: str, value: Any, save: bool = False) -> None:
        with self._lock:
            parts = dotted_key.split(".")
            current = self._data
            for part in parts[:-1]:
                current = current.setdefault(part, {})
            current[parts[-1]] = value
            if save:
                self.save()

    def update(self, values: dict[str, Any], save: bool = True) -> None:
        with self._lock:
            self._data = _deep_merge(self._data, values)
            if save:
                self.save()

    def snapshot(self) -> dict[str, Any]:
        with self._lock:
            return copy.deepcopy(self._data)

    def resolved_download_directory(self) -> Path:
        value = Path(str(self.get("download.default_directory", "downloads"))).expanduser()
        return value if value.is_absolute() else PROJECT_ROOT / value

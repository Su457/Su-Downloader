from __future__ import annotations

import logging
import re
import shlex
import shutil
from pathlib import Path
from typing import Any, Callable

from core.models import DownloadTask


logger = logging.getLogger("su_downloader")


QUALITY_FORMATS = {
    "best": "bv*+ba/b",
    "2160": "bv*[height<=2160]+ba/b[height<=2160]/b",
    "1440": "bv*[height<=1440]+ba/b[height<=1440]/b",
    "1080": "bv*[height<=1080]+ba/b[height<=1080]/b",
    "720": "bv*[height<=720]+ba/b[height<=720]/b",
    # Douyin labels its SD tier as 540P in the UI while the web stream may
    # report the PAL-aligned stored height of 576 pixels.
    "540": "bv*[height<=576]+ba/b[height<=576]/b",
    "480": "bv*[height<=480]+ba/b[height<=480]/b",
}

SITE_DIRECTORIES = {
    "youtube": "YouTube",
    "bilibili": "Bilibili",
    "twitter": "Twitter",
    "x": "Twitter",

    "tiktok": "TikTok",
    "douyin": "抖音",

    "instagram": "Instagram",
    "facebook": "Facebook",
    "reddit": "Reddit",
    "vimeo": "Vimeo",
}

INVALID_FILENAME = re.compile(r'[<>:"/\\|?*\x00-\x1f]')
ANSI_ESCAPE = re.compile(r"\x1b(?:\[[0-?]*[ -/]*[@-~]|\][^\x07]*(?:\x07|\x1b\\))")
LEGACY_PART_SUFFIX = re.compile(
    r"(?:\.part|\.ytdl|\.temp\.[^.]+|\.f[^.]+\..+(?:\.part|\.ytdl)?)$",
    re.IGNORECASE,
)


def human_bytes(value: int | float | None) -> str:
    if not value:
        return "--"
    size = float(value)
    units = ("B", "KB", "MB", "GB", "TB")
    for unit in units:
        if abs(size) < 1024 or unit == units[-1]:
            return f"{size:.0f} {unit}" if unit == "B" else f"{size:.1f} {unit}"
        size /= 1024
    return "--"


def human_duration(seconds: int | float | None) -> str:
    if seconds is None:
        return "--:--"
    total = max(0, int(seconds))
    hours, remainder = divmod(total, 3600)
    minutes, secs = divmod(remainder, 60)
    return f"{hours:02d}:{minutes:02d}:{secs:02d}" if hours else f"{minutes:02d}:{secs:02d}"


def human_speed(value: int | float | None) -> str:
    return f"{human_bytes(value)}/s" if value else "--"


def safe_filename(value: str, fallback: str = "video") -> str:
    cleaned = INVALID_FILENAME.sub("_", value).strip().rstrip(".")
    return cleaned[:180] or fallback


def site_directory(site: str) -> str:
    normalized = site.lower()
    for key, name in SITE_DIRECTORIES.items():
        if key in normalized:
            return name
    return "Other"


def unique_filename(directory: Path, stem: str, suffix: str) -> str:
    candidate = safe_filename(stem)
    index = 1
    while (directory / f"{candidate}.{suffix}").exists():
        candidate = f"{safe_filename(stem)}({index})"
        index += 1
    return candidate


def unique_directory_name(directory: Path, stem: str) -> str:
    candidate = safe_filename(stem)
    index = 1
    while (directory / candidate).exists():
        candidate = f"{safe_filename(stem)}({index})"
        index += 1
    return candidate


def task_temp_directory(task: DownloadTask) -> Path:
    task_id = re.sub(r"[^A-Za-z0-9_-]", "_", task.task_id)
    return Path(task.output_dir).expanduser() / ".su-downloader" / task_id


def _is_within(path: Path, directory: Path) -> bool:
    try:
        path.relative_to(directory)
        return True
    except ValueError:
        return False


def cleanup_task_temp_directory(task: DownloadTask) -> list[str]:
    """Remove only the isolated temporary directory owned by one task."""
    output_dir = Path(task.output_dir).expanduser().resolve()
    temp_root = (output_dir / ".su-downloader").resolve()
    temp_dir = task_temp_directory(task).resolve()
    if not _is_within(temp_dir, temp_root) or temp_dir == temp_root:
        return ["临时目录路径不安全，已拒绝清理"]

    errors: list[str] = []
    if temp_dir.exists():
        try:
            shutil.rmtree(temp_dir)
        except OSError as exc:
            errors.append(f"{temp_dir}: {exc}")
    try:
        if temp_root.exists() and not any(temp_root.iterdir()):
            temp_root.rmdir()
    except OSError:
        pass
    return errors


def cleanup_task_artifacts(task: DownloadTask, include_legacy: bool = True) -> list[str]:
    """Delete a task's final result and owned temporary/legacy partial files."""
    errors = cleanup_task_temp_directory(task)
    output_dir = Path(task.output_dir).expanduser().resolve()

    if task.download_type == "gallery":
        # Gallery results are folders of numbered images inside output_dir.
        targets = {output_dir / safe_filename(task.filename)}
        if task.result_path:
            targets.add(Path(task.result_path).expanduser().resolve())
        for target in targets:
            if target.is_dir() and target != output_dir and _is_within(target, output_dir):
                try:
                    shutil.rmtree(target)
                except OSError as exc:
                    errors.append(f"{target}: {exc}")
        return errors

    if task.result_path:
        result_path = Path(task.result_path).expanduser().resolve()
        if result_path.is_file() and _is_within(result_path, output_dir):
            try:
                result_path.unlink()
            except OSError as exc:
                errors.append(f"{result_path}: {exc}")

    if include_legacy and "%(" not in task.filename and output_dir.is_dir():
        stem = safe_filename(task.filename)
        try:
            candidates = list(output_dir.iterdir())
        except OSError as exc:
            errors.append(f"{output_dir}: {exc}")
            return errors
        for candidate in candidates:
            if not candidate.is_file() or not candidate.name.startswith(f"{stem}."):
                continue
            suffix = candidate.name[len(stem) :]
            if not LEGACY_PART_SUFFIX.fullmatch(suffix):
                continue
            try:
                candidate.unlink()
            except OSError as exc:
                errors.append(f"{candidate}: {exc}")
    return errors


def clean_ydl_error(error: object) -> str:
    """Remove terminal colour codes and make common authentication failures actionable."""
    message = ANSI_ESCAPE.sub("", str(error)).strip()
    normalized = message.replace("’", "'").replace("‘", "'")
    if "sign in to confirm you're not a bot" in normalized.lower():
        return (
            "YouTube 要求登录验证。请打开“设置 → 网络与认证”，选择已登录 "
            "YouTube 的浏览器（建议 Edge 或 Chrome），保存后重试；也可以选择 "
            "Netscape 格式的 cookies.txt 文件。请先关闭该浏览器，以免 Cookie 数据库被占用。"
        )
    if "the page needs to be reloaded" in normalized.lower():
        return (
            "YouTube 拒绝了当前 Cookie 会话。请在浏览器中重新登录并重新导出 cookies.txt，"
            "或清空 Cookie 文件后使用匿名解析。"
        )
    if "video unavailable" in normalized.lower() or "this video is unavailable" in normalized.lower():
        return (
            "该 YouTube 视频当前不可用，可能已被删除、设为私密，或受到账号、地区限制。"
            "请先在浏览器中确认该链接可以正常播放。"
        )
    if "unable to rename file" in normalized.lower() or "winerror 32" in normalized.lower():
        return (
            "输出文件正被其他任务或程序占用，无法完成合并。"
            "请关闭播放器或文件预览后重新下载；新任务已使用独立临时目录避免互相冲突。"
        )
    if "postprocessing: conversion failed" in normalized.lower():
        return "FFmpeg 音视频合并或格式转换失败，请检查 FFmpeg 配置后重新下载。"
    if "error opening output files: invalid argument" in normalized.lower():
        return (
            "FFmpeg 无法创建输出文件：所选容器可能不支持源视频编码。"
            "WEBM 请使用 VP8/VP9/AV1 与 Opus，或改用兼容性更好的 MP4/MKV。"
        )
    return message


def is_cookie_session_error(error: object) -> bool:
    message = ANSI_ESCAPE.sub("", str(error)).lower()
    return "the page needs to be reloaded" in message


def apply_js_runtime_options(options: dict[str, Any]) -> str:
    """Enable the best installed JS runtime required by current YouTube extraction."""
    for runtime, executable in (
        ("deno", "deno"),
        ("node", "node"),
        ("quickjs", "qjs"),
    ):
        path = shutil.which(executable)
        if path:
            options["js_runtimes"] = {runtime: {"path": path}}
            return runtime
    return ""


def apply_network_options(options: dict[str, Any], config: dict[str, Any]) -> None:
    """Apply proxy and cookie authentication consistently to parse and download calls."""
    network = config.get("network", {})
    if network.get("proxy_enabled") and network.get("proxy_url"):
        options["proxy"] = network["proxy_url"]

    cookie_file = str(network.get("cookie_file") or "").strip()
    browser = str(network.get("cookies_from_browser") or "").strip().lower()
    if cookie_file:
        options["cookiefile"] = str(Path(cookie_file).expanduser())
    elif browser:
        options["cookiesfrombrowser"] = (browser,)


def apply_shared_runtime_options(options: dict[str, Any], config: dict[str, Any]) -> None:
    """Apply the runtime options shared by parse and download calls.

    Covers JS runtime detection, proxy/cookie auth, FFmpeg location and the
    advanced CLI-style overrides, in one place for both code paths.
    """
    apply_js_runtime_options(options)
    apply_network_options(options, config)
    ffmpeg_location = str(config.get("advanced", {}).get("ffmpeg_location", "") or "").strip()
    if ffmpeg_location:
        options["ffmpeg_location"] = ffmpeg_location
    apply_advanced_options(
        options, str(config.get("advanced", {}).get("yt_dlp_args", "") or "")
    )


def parse_rate(value: str) -> int:
    """Parse a human rate limit like '5M' or '512K' into bytes per second."""
    match = re.fullmatch(r"(?i)(\d+(?:\.\d+)?)\s*([kmgt]?)(?:i?b)?", value.strip())
    if not match:
        raise ValueError(f"无效的限速值：{value}")
    multipliers = {"": 1, "k": 1024, "m": 1024**2, "g": 1024**3, "t": 1024**4}
    return int(float(match.group(1)) * multipliers[match.group(2).lower()])


def apply_advanced_options(options: dict[str, Any], text: str) -> None:
    """Apply a useful, explicit subset of yt-dlp CLI-style advanced options."""
    if not text.strip():
        return
    tokens = shlex.split(text, posix=False)
    bool_map = {
        "--write-subs": "writesubtitles",
        "--write-auto-subs": "writeautomaticsub",
        "--no-playlist": "noplaylist",
        "--ignore-errors": "ignoreerrors",
        "--continue": "continuedl",
    }
    value_map: dict[str, tuple[str, Callable[[str], Any]]] = {
        "--proxy": ("proxy", str),
        "--socket-timeout": ("socket_timeout", float),
        "--retries": ("retries", int),
        "--fragment-retries": ("fragment_retries", int),
        "--concurrent-fragments": ("concurrent_fragment_downloads", int),
        "--limit-rate": ("ratelimit", parse_rate),
        "--ffmpeg-location": ("ffmpeg_location", str),
        "--cookies": ("cookiefile", str),
        "--cookies-from-browser": ("cookiesfrombrowser", lambda value: (value,)),
    }
    index = 0
    while index < len(tokens):
        token = tokens[index]
        if token in bool_map:
            options[bool_map[token]] = True
        elif token in {"--embed-thumbnail", "--add-metadata", "--embed-metadata"}:
            processors = options.setdefault("postprocessors", [])
            if token == "--embed-thumbnail":
                options["writethumbnail"] = True
                processors.append({"key": "EmbedThumbnail"})
            else:
                processors.append({"key": "FFmpegMetadata"})
        elif token in {"--embed-subs", "--embed-subtitles"}:
            options["writesubtitles"] = True
            options.setdefault("postprocessors", []).append({"key": "FFmpegEmbedSubtitle"})
        else:
            name, separator, inline_value = token.partition("=")
            if name not in value_map:
                raise ValueError(f"暂不支持的高级参数：{name}")
            if not separator:
                index += 1
                if index >= len(tokens):
                    raise ValueError(f"参数 {name} 缺少值")
                inline_value = tokens[index]
            key, converter = value_map[name]
            options[key] = converter(inline_value.strip('"'))
        index += 1


def build_ydl_options(
    task: DownloadTask,
    config: dict[str, Any],
    progress_hook: Callable[[dict[str, Any]], None],
    postprocessor_hook: Callable[[dict[str, Any]], None] | None = None,
) -> dict[str, Any]:
    output_dir = Path(task.output_dir)
    output_dir.mkdir(parents=True, exist_ok=True)
    template = task.filename.strip() or "%(title)s"
    if "%(" not in template:
        template = safe_filename(template)
    else:
        template = template.replace("/", "_").replace("\\", "_").replace("..", "_")

    options: dict[str, Any] = {
        "outtmpl": str(output_dir / f"{template}.%(ext)s"),
        "paths": {
            "home": str(output_dir),
            "temp": str(task_temp_directory(task)),
        },
        "noplaylist": True,
        "quiet": True,
        "no_warnings": True,
        "windowsfilenames": True,
        "progress_hooks": [progress_hook],
        "retries": int(config.get("download", {}).get("retries", 3)),
        "fragment_retries": int(config.get("download", {}).get("retries", 3)),
        "overwrites": task.conflict_action == "overwrite",
        "nooverwrites": task.conflict_action == "skip",
    }
    rate_limit = str(config.get("download", {}).get("rate_limit", "") or "").strip()
    if rate_limit and rate_limit != "0":
        try:
            options["ratelimit"] = parse_rate(rate_limit)
        except ValueError:
            logger.warning("忽略无效的下载限速配置：%s", rate_limit)
    if postprocessor_hook:
        options["postprocessor_hooks"] = [postprocessor_hook]

    is_audio = task.download_type in {"audio", "mp3"} or task.file_format in {"mp3", "flac"}
    if is_audio:
        options["format"] = "ba/b"
        codec = "mp3" if task.download_type == "mp3" else task.file_format
        if codec not in {"mp3", "flac", "m4a", "opus", "wav"}:
            codec = "mp3"
        options.setdefault("postprocessors", []).append(
            {"key": "FFmpegExtractAudio", "preferredcodec": codec, "preferredquality": "0"}
        )
    else:
        options["format"] = QUALITY_FORMATS.get(task.quality, QUALITY_FORMATS["best"])
        if task.file_format == "webm":
            height_filter = "" if task.quality == "best" else f"[height<={task.quality}]"
            options["format"] = (
                f"bv*[ext=webm]{height_filter}+ba[ext=webm]/"
                f"b[ext=webm]{height_filter}/b[ext=webm]"
            )
        if task.file_format in {"mp4", "mkv", "webm"}:
            options["merge_output_format"] = task.file_format

    if task.subtitle_download or task.download_type == "video_subs":
        options["writesubtitles"] = True
        options["writeautomaticsub"] = True
        options["subtitleslangs"] = task.subtitle_languages or ["zh-Hans", "en"]
        options["subtitlesformat"] = "srt/best"
        if task.subtitle_embed and not is_audio:
            options.setdefault("postprocessors", []).append({"key": "FFmpegEmbedSubtitle"})

    apply_shared_runtime_options(options, config)
    if task.info.get("cookie_fallback"):
        options.pop("cookiefile", None)
        options.pop("cookiesfrombrowser", None)
    return options

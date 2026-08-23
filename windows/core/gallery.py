from __future__ import annotations

import json
import logging
import re
import threading
import time
import urllib.request
from datetime import datetime
from http.cookiejar import CookieJar
from pathlib import Path
from typing import Any, NamedTuple
from urllib.parse import parse_qs, urlencode, urlsplit
from urllib.request import Request

from PySide6.QtCore import QObject, Signal, Slot

from core.downloader import DownloadCancelled
from core.formatter import (
    apply_shared_runtime_options,
    cleanup_task_temp_directory,
    safe_filename,
)
from core.models import DownloadTask


logger = logging.getLogger("su_downloader")

DETAIL_API = "https://www.douyin.com/aweme/v1/web/aweme/detail/"
DOUYIN_HOSTS = {
    "douyin.com",
    "www.douyin.com",
    "v.douyin.com",
    "iesdouyin.com",
    "www.iesdouyin.com",
}
SHORT_HOSTS = {"v.douyin.com", "iesdouyin.com", "www.iesdouyin.com"}
USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
)
API_HEADERS = {"User-Agent": USER_AGENT, "Referer": "https://www.douyin.com/"}

NOTE_PATH = re.compile(r"^/(?:share/)?(?:note|slides)/(\d+)")
VIDEO_PATH = re.compile(r"^/(?:share/)?video/(\d+)")
IMAGE_NUMBER = re.compile(r"^\d+(?:_live)?\.\w+$")

CONTENT_TYPE_EXT = {
    "image/jpeg": ".jpg",
    "image/jpg": ".jpg",
    "image/png": ".png",
    "image/webp": ".webp",
    "image/heic": ".heic",
    "image/heif": ".heif",
    "image/gif": ".gif",
    "image/avif": ".avif",
    "image/bmp": ".bmp",
}
VIDEO_CONTENT_TYPE_EXT = {
    "video/mp4": ".mp4",
    "video/quicktime": ".mov",
    "video/webm": ".webm",
}
URL_IMAGE_EXT = (
    ".jpg",
    ".jpeg",
    ".png",
    ".webp",
    ".heic",
    ".heif",
    ".gif",
    ".avif",
    ".bmp",
)
URL_VIDEO_EXT = (".mp4", ".mov", ".webm")


class GalleryError(Exception):
    """Douyin gallery failure with a user-facing message."""


class DouyinTarget(NamedTuple):
    aweme_id: str
    kind: str  # "note" (image gallery), "video" or "short" (unresolved share link)


class GalleryAsset(NamedTuple):
    """One gallery item and its optional Live Photo / animated companion."""

    image_candidates: list[str]
    motion_candidates: list[str]
    is_gif: bool


def classify_douyin_url(url: str) -> DouyinTarget | None:
    """Classify a douyin URL without any network access."""
    split = urlsplit(url)
    host = (split.hostname or "").lower()
    if host not in DOUYIN_HOSTS:
        return None
    path = split.path or "/"
    if match := NOTE_PATH.match(path):
        return DouyinTarget(match.group(1), "note")
    if match := VIDEO_PATH.match(path):
        return DouyinTarget(match.group(1), "video")
    modal_id = (parse_qs(split.query).get("modal_id") or [""])[0]
    if modal_id.isdigit():
        return DouyinTarget(modal_id, "video")
    if host in SHORT_HOSTS:
        return DouyinTarget("", "short")
    return None


def _build_opener(config: dict[str, Any], cookiejar: CookieJar | None = None):
    handlers = []
    network = config.get("network", {}) or {}
    if network.get("proxy_enabled") and str(network.get("proxy_url") or "").strip():
        raw = str(network["proxy_url"]).strip()
        if "://" not in raw:
            raw = f"{str(network.get('proxy_type') or 'http').lower()}://{raw}"
        handlers.append(urllib.request.ProxyHandler({"http": raw, "https": raw}))
    if cookiejar is not None:
        handlers.append(urllib.request.HTTPCookieProcessor(cookiejar))
    return urllib.request.build_opener(*handlers)


def _load_cookiejar(config: dict[str, Any]) -> tuple[CookieJar | None, bool]:
    """Reuse yt-dlp's cookie loading (cookie file or browser) for the Douyin API."""
    try:
        import yt_dlp
    except ImportError:
        return None, False
    options: dict[str, Any] = {"quiet": True, "no_warnings": True}
    apply_shared_runtime_options(options, config)
    if "cookiefile" not in options and "cookiesfrombrowser" not in options:
        return None, False
    try:
        with yt_dlp.YoutubeDL(options) as ydl:
            return ydl.cookiejar, True
    except Exception as exc:
        logger.warning("抖音图集 Cookie 加载失败：%s", exc)
        return None, True


def _http_get(request: Request, config: dict[str, Any], timeout: float, cookiejar=None):
    """Perform every gallery HTTP call so tests can fake this single seam."""
    opener = _build_opener(config, cookiejar)
    with opener.open(request, timeout=timeout) as response:
        return response.read(), response.geturl(), response.headers


def resolve_douyin_short_link(
    url: str, config: dict[str, Any]
) -> tuple[str, DouyinTarget | None]:
    """Follow a v.douyin.com share link and classify its target page.

    The target may be None (e.g. a profile page); callers decide whether the
    original URL should still be handed to yt-dlp.
    """
    request = Request(url, headers={"User-Agent": USER_AGENT})
    try:
        _body, final_url, _headers = _http_get(request, config, timeout=15)
    except Exception as exc:
        raise GalleryError(
            f"无法打开抖音分享短链：{exc}\n请检查网络或代理设置后重试。"
        ) from exc
    return final_url, classify_douyin_url(final_url)


def _jar_has_douyin(cookiejar: CookieJar | None) -> bool:
    if cookiejar is None:
        return False
    return any("douyin" in str(cookie.domain or "").lower() for cookie in cookiejar)


def fetch_aweme_detail(aweme_id: str, config: dict[str, Any]) -> dict[str, Any]:
    """Query the same web detail API yt-dlp's Douyin extractor uses.

    ``aid=6383`` identifies the douyin webapp; without it the API downgrades
    the response and filters image galleries out (filter_reason=images_base).
    Douyin cookies (visitor or logged-in) are required for any response.
    """
    cookiejar, cookies_configured = _load_cookiejar(config)
    query = urlencode(
        {"aweme_id": aweme_id, "device_platform": "webapp", "aid": "6383"}
    )
    request = Request(f"{DETAIL_API}?{query}", headers=API_HEADERS)
    try:
        raw, _url, _headers = _http_get(request, config, timeout=20, cookiejar=cookiejar)
        payload = json.loads(raw.decode("utf-8", errors="replace"))
    except Exception as exc:
        raise GalleryError(f"无法访问抖音接口：{exc}\n请检查网络或代理设置后重试。") from exc
    detail = payload.get("aweme_detail") if isinstance(payload, dict) else None
    if not detail:
        if cookies_configured and cookiejar is None:
            raise GalleryError(
                "抖音 Cookie 加载失败（浏览器可能正在运行）。\n"
                "请关闭对应浏览器后重试，或在“设置 → 网络与认证”中改用导出的 cookies.txt 文件。"
            )
        if cookiejar is not None and not _jar_has_douyin(cookiejar):
            raise GalleryError(
                "当前配置的 Cookie 里没有抖音（douyin.com）的凭据。\n"
                "请导出包含抖音的 cookies.txt，或更换“从浏览器读取 Cookie”的浏览器选择。"
            )
        raise GalleryError(
            "抖音未返回图集信息，当前 Cookie 对抖音可能已失效。\n"
            "请在浏览器中打开 www.douyin.com（建议登录），重新导出 cookies.txt 后再试。"
        )
    return detail


def _url_candidates(value: Any) -> list[str]:
    """Normalize the URL container shapes used by Douyin's web/app payloads."""
    candidates: list[str] = []
    if isinstance(value, str):
        if value.startswith("http"):
            candidates.append(value)
    elif isinstance(value, list):
        for item in value:
            candidates.extend(_url_candidates(item))
    elif isinstance(value, dict):
        for key in ("url_list", "urlList", "src", "url"):
            candidates.extend(_url_candidates(value.get(key)))
    return list(dict.fromkeys(candidates))


def _is_gif_item(item: dict[str, Any], candidates: list[str]) -> bool:
    markers = (
        item.get("format"),
        item.get("image_type"),
        item.get("imageType"),
        item.get("mime_type"),
        item.get("mimeType"),
        item.get("type"),
    )
    if any("gif" in str(value or "").lower() for value in markers):
        return True
    return any(urlsplit(url).path.lower().endswith(".gif") for url in candidates)


def extract_gallery_assets(detail: dict[str, Any]) -> list[GalleryAsset]:
    """Extract static images plus Live Photo/GIF motion resources per item."""
    assets: list[GalleryAsset] = []
    for item in detail.get("images") or []:
        if not isinstance(item, dict):
            continue
        image_candidates = _url_candidates(item.get("url_list") or item.get("urlList"))
        if not image_candidates:
            image_candidates = _url_candidates(
                item.get("download_url_list") or item.get("downloadUrlList")
            )

        video = item.get("video") or {}
        motion_candidates: list[str] = []
        if isinstance(video, dict):
            # Current web payload uses play_addr.url_list. Older/app-shaped
            # payloads may expose playAddr[{src}] or only download_addr.
            for key in ("play_addr", "playAddr", "download_addr", "downloadAddr"):
                motion_candidates.extend(_url_candidates(video.get(key)))
        motion_candidates = list(dict.fromkeys(motion_candidates))

        if image_candidates or motion_candidates:
            assets.append(
                GalleryAsset(
                    image_candidates,
                    motion_candidates,
                    _is_gif_item(item, image_candidates),
                )
            )
    return assets


def extract_image_urls(detail: dict[str, Any]) -> list[list[str]]:
    """Return static candidate URL lists (kept for parser compatibility)."""
    return [
        asset.image_candidates
        for asset in extract_gallery_assets(detail)
        if asset.image_candidates
    ]


def parse_gallery_detail(detail: dict[str, Any], original_url: str) -> dict[str, Any]:
    """Normalize an aweme detail payload into the parser info-dict shape."""
    assets = extract_gallery_assets(detail)
    if not assets:
        raise GalleryError("该链接不是图集（未找到图片），请确认分享的是图文/图集内容。")
    aweme_id = str(detail.get("aweme_id") or "")
    description = str(detail.get("desc") or "").strip()
    author = detail.get("author") or {}
    create_time = detail.get("create_time")
    try:
        upload_date = (
            datetime.fromtimestamp(int(create_time)).strftime("%Y%m%d") if create_time else ""
        )
    except (TypeError, ValueError, OSError):
        upload_date = ""
    thumbnail = next(
        (
            asset.image_candidates[0]
            for asset in assets
            if asset.image_candidates
        ),
        "",
    )
    return {
        "id": aweme_id,
        "title": description or f"抖音图集-{aweme_id}",
        "uploader": str(author.get("nickname") or "未知作者"),
        "duration": None,
        "upload_date": upload_date,
        "description": description,
        "thumbnail": thumbnail,
        "webpage_url": f"https://www.douyin.com/note/{aweme_id}",
        "original_url": original_url,
        "site": "Douyin",
        "formats": [],
        "estimated_size": 0,
        "best_height": 0,
        "is_gallery": True,
        "image_count": len(assets),
        "motion_count": sum(bool(asset.motion_candidates) for asset in assets),
        "gif_count": sum(asset.is_gif for asset in assets),
    }


def parse_douyin_gallery(
    url: str, config: dict[str, Any], aweme_id: str = ""
) -> dict[str, Any]:
    """Parse a douyin image-gallery URL into the standard info dict."""
    if not aweme_id:
        target = classify_douyin_url(url)
        if target and target.kind == "short":
            _final_url, target = resolve_douyin_short_link(url, config)
        if not target or not target.aweme_id:
            raise GalleryError("无法从该抖音链接中识别图集 ID，请复制完整的分享链接重试。")
        aweme_id = target.aweme_id
    detail = fetch_aweme_detail(aweme_id, config)
    return parse_gallery_detail(detail, url)


def _image_suffix(url: str, content_type: str | None = None) -> str:
    if content_type:
        suffix = CONTENT_TYPE_EXT.get(content_type.split(";")[0].strip().lower())
        if suffix:
            return suffix
    path = urlsplit(url).path.lower()
    for ext in URL_IMAGE_EXT:
        if path.endswith(ext):
            return ".jpg" if ext == ".jpeg" else ext
    return ".jpg"


def _motion_suffix(url: str, content_type: str | None = None) -> str:
    if content_type:
        suffix = VIDEO_CONTENT_TYPE_EXT.get(content_type.split(";")[0].strip().lower())
        if suffix:
            return suffix
    path = urlsplit(url).path.lower()
    for ext in URL_VIDEO_EXT:
        if path.endswith(ext):
            return ext
    return ".mp4"


class GalleryDownloadWorker(QObject):
    """Downloads a douyin image gallery into one folder per task."""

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

    @Slot()
    def run(self) -> None:
        try:
            self.status_changed.emit(self.task.task_id, "downloading")
            logger.info("开始下载图集：%s (%s)", self.task.title, self.task.url)
            assets = self._fetch_assets()
            folder = self._prepare_folder()
            saved, total_bytes = self._download_assets(assets, folder)
            cleanup_task_temp_directory(self.task)
            logger.info(
                "图集下载完成：%s -> %s（%d 项媒体）",
                self.task.title,
                folder,
                len(saved),
            )
            self.finished.emit(
                self.task.task_id,
                {
                    "result_path": str(folder),
                    "total_bytes": total_bytes,
                    "image_count": len(assets),
                    "media_count": len(saved),
                },
            )
        except DownloadCancelled:
            logger.info("图集任务已取消：%s", self.task.title)
            self.cancelled.emit(self.task.task_id)
        except Exception as exc:
            if self._cancelled.is_set():
                logger.info("图集任务已取消：%s", self.task.title)
                self.cancelled.emit(self.task.task_id)
            else:
                message = str(exc).strip() or exc.__class__.__name__
                logger.error("图集下载失败：%s (%s)", self.task.title, message)
                self.failed.emit(self.task.task_id, message)

    def _resolve_aweme_id(self) -> str:
        target = classify_douyin_url(self.task.url)
        if target and target.kind == "short":
            _final_url, target = resolve_douyin_short_link(self.task.url, self.config)
        if not target or not target.aweme_id:
            raise GalleryError("无法从任务链接中解析出抖音图集 ID，请重新解析后再下载。")
        return target.aweme_id

    def _fetch_assets(self) -> list[GalleryAsset]:
        # Always refetch: CDN URLs expire and retry/restore paths have no cache.
        detail = fetch_aweme_detail(self._resolve_aweme_id(), self.config)
        assets = extract_gallery_assets(detail)
        if not assets:
            raise GalleryError("该链接不是图集（未找到图片），可能内容已被删除或设为私密。")
        return assets

    def _prepare_folder(self) -> Path:
        output_dir = Path(self.task.output_dir).expanduser()
        output_dir.mkdir(parents=True, exist_ok=True)
        folder = output_dir / safe_filename(self.task.filename, fallback="douyin-gallery")
        folder.mkdir(parents=True, exist_ok=True)
        if self.task.conflict_action == "overwrite":
            for stale in folder.iterdir():
                if stale.is_file() and IMAGE_NUMBER.fullmatch(stale.name):
                    stale.unlink(missing_ok=True)
        return folder

    def _download_assets(
        self, assets: list[GalleryAsset], folder: Path
    ) -> tuple[list[Path], int]:
        total = sum(
            bool(asset.image_candidates) + bool(asset.motion_candidates)
            for asset in assets
        )
        width = max(2, len(str(len(assets))))
        downloaded_bytes = 0
        saved: list[Path] = []
        started = time.monotonic()
        completed = 0
        for index, asset in enumerate(assets, start=1):
            resources = (
                (asset.image_candidates, "", False),
                (asset.motion_candidates, "_live", True),
            )
            for candidates, name_suffix, is_motion in resources:
                if not candidates:
                    continue
                self._check_control()
                path, size = self._download_one(
                    candidates, folder, index, width, name_suffix, is_motion
                )
                saved.append(path)
                downloaded_bytes += size
                completed += 1
                elapsed = max(time.monotonic() - started, 0.001)
                self.progress.emit(
                    self.task.task_id,
                    {
                        "progress": min(99.5, completed * 100 / total),
                        "downloaded_bytes": downloaded_bytes,
                        "total_bytes": 0,
                        "speed": downloaded_bytes / elapsed,
                        "eta": None,
                        "status": "downloading",
                    },
                )
        return saved, downloaded_bytes

    def _download_one(
        self,
        candidates: list[str],
        folder: Path,
        index: int,
        width: int,
        name_suffix: str = "",
        is_motion: bool = False,
    ) -> tuple[Path, int]:
        stem = f"{index:0{width}d}{name_suffix}"
        errors: list[str] = []
        for url in candidates:
            self._check_control()
            request = Request(url, headers=API_HEADERS)
            try:
                data, _final_url, headers = _http_get(request, self.config, timeout=30)
            except Exception as exc:
                errors.append(str(exc))
                continue
            if not data:
                errors.append("返回空内容")
                continue
            content_type = headers.get("Content-Type") if headers else None
            suffix = (
                _motion_suffix(url, content_type)
                if is_motion
                else _image_suffix(url, content_type)
            )
            target = folder / f"{stem}{suffix}"
            if self.task.conflict_action == "skip" and target.exists():
                return target, target.stat().st_size
            try:
                target.write_bytes(data)
            except OSError as exc:
                raise GalleryError(f"写入图片失败：{target}（{exc}）") from exc
            return target, len(data)
        raise GalleryError(f"第 {index} 张图片下载失败：{'；'.join(errors[:2])}")

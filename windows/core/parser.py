from __future__ import annotations

import html
import logging
import re
import threading
from typing import Any
from urllib.parse import unquote, urlsplit

from core.formatter import (
    apply_shared_runtime_options,
    clean_ydl_error,
    is_cookie_session_error,
)
from core.douyin_resolver import DouyinResolver, ResolverCancelled, ResolverError
from core.gallery import (
    GalleryError,
    classify_douyin_url,
    parse_douyin_gallery,
    resolve_douyin_short_link,
)


logger = logging.getLogger("su_downloader")


class ParseCancelled(RuntimeError):
    """Raised when the user cancels an in-flight metadata parse."""


URL_PATTERN = re.compile(
    r"(?i)(?:https?://|www\.)[^\s<>\"'`|，。；！？、…》〉】」』“”‘’]+"
)
BARE_MEDIA_URL_PATTERN = re.compile(
    r"(?i)(?<![\w@])(?:"
    r"youtu\.be|(?:www\.|m\.)?youtube\.com|b23\.tv|(?:www\.)?bilibili\.com|"
    r"v\.douyin\.com|(?:www\.)?douyin\.com|(?:www\.)?tiktok\.com|"
    r"(?:www\.)?(?:twitter|x)\.com|(?:www\.)?instagram\.com"
    r")[^\s<>\"'`|，。；！？、…》〉】」』“”‘’]*"
)
PREFERRED_MEDIA_HOSTS = (
    "youtube.com",
    "youtu.be",
    "bilibili.com",
    "b23.tv",
    "douyin.com",
    "tiktok.com",
    "twitter.com",
    "x.com",
    "instagram.com",
)
TRAILING_PUNCTUATION = ".,;:!?，。；！？、…》〉】」』”’"
ZERO_WIDTH_TRANSLATION = str.maketrans("", "", "\u200b\u200c\u200d\u2060\ufeff")


def _trim_url(candidate: str) -> str:
    candidate = candidate.strip().rstrip(TRAILING_PUNCTUATION)
    for opening, closing in (("(", ")"), ("[", "]"), ("{", "}")):
        while candidate.endswith(closing) and candidate.count(closing) > candidate.count(opening):
            candidate = candidate[:-1]
    return candidate


def extract_media_url(text: str) -> str:
    """Extract a usable URL from plain links or noisy copied share text."""
    cleaned = html.unescape(str(text or "")).translate(ZERO_WIDTH_TRANSLATION).replace("\\/", "/")
    if not re.search(r"(?i)https?://", cleaned) and re.search(r"(?i)https?%3a%2f%2f", cleaned):
        cleaned = unquote(cleaned)

    candidates = [_trim_url(match.group(0)) for match in URL_PATTERN.finditer(cleaned)]
    if not candidates:
        candidates = [
            f"https://{_trim_url(match.group(0))}"
            for match in BARE_MEDIA_URL_PATTERN.finditer(cleaned)
        ]

    valid: list[str] = []
    for candidate in candidates:
        if candidate.lower().startswith("www."):
            candidate = f"https://{candidate}"
        parsed = urlsplit(candidate)
        if parsed.scheme.lower() in {"http", "https"} and parsed.netloc:
            valid.append(candidate)
    if not valid:
        return ""

    return next(
        (
            candidate
            for candidate in valid
            if any(
                (urlsplit(candidate).hostname or "").lower() == host
                or (urlsplit(candidate).hostname or "").lower().endswith(f".{host}")
                for host in PREFERRED_MEDIA_HOSTS
            )
        ),
        valid[0],
    )


class VideoParser:
    def __init__(
        self,
        config: dict[str, Any] | None = None,
        cancel_event: threading.Event | None = None,
    ) -> None:
        self.config = config or {}
        self.cancel_event = cancel_event

    def _check_cancelled(self) -> None:
        if self.cancel_event and self.cancel_event.is_set():
            raise ParseCancelled("解析已取消")

    def parse(self, url: str) -> dict[str, Any]:
        self._check_cancelled()
        normalized_url = extract_media_url(url)
        if not normalized_url:
            raise ValueError("未识别到有效的视频链接，请检查粘贴内容。")

        # Douyin image galleries (图集) are not supported by yt-dlp; route them
        # to the dedicated gallery parser before trying yt-dlp at all.
        douyin = classify_douyin_url(normalized_url)
        douyin_video_url = normalized_url
        if douyin and douyin.kind == "note":
            result = parse_douyin_gallery(
                normalized_url, self.config, aweme_id=douyin.aweme_id
            )
            self._check_cancelled()
            return result
        if douyin and douyin.kind == "short":
            # Resolve only to detect galleries; for everything else yt-dlp gets
            # the original share link so cookieless generic extraction of video
            # share pages keeps working exactly as before.
            try:
                resolved_url, target = resolve_douyin_short_link(normalized_url, self.config)
            except GalleryError:
                target = None
            self._check_cancelled()
            if target and target.kind == "note":
                result = parse_douyin_gallery(
                    normalized_url, self.config, aweme_id=target.aweme_id
                )
                self._check_cancelled()
                return result
            if target and target.kind == "video":
                douyin = target
                douyin_video_url = resolved_url

        if douyin and douyin.kind == "video":
            try:
                resolver_options = (
                    {"cancel_event": self.cancel_event} if self.cancel_event else {}
                )
                resolved = DouyinResolver(self.config, **resolver_options).resolve(
                    douyin_video_url
                )
                self._check_cancelled()
                return resolved.as_parser_info(normalized_url)
            except ResolverCancelled as exc:
                raise ParseCancelled("解析已取消") from exc
            except ResolverError as exc:
                # The web-player path is an enhancement. Keep the existing
                # yt-dlp extractor as a safe fallback when Douyin serves a
                # verification page or Playwright/FFprobe is unavailable.
                logger.warning("[Resolver] 抖音网页高清解析失败，回退 yt-dlp：%s", exc)

        try:
            import yt_dlp
        except ImportError as exc:
            raise RuntimeError("缺少 yt-dlp，请先运行 pip install -r requirements.txt") from exc

        options: dict[str, Any] = {
            "quiet": True,
            "no_warnings": True,
            "noplaylist": True,
            "skip_download": True,
            "socket_timeout": 20,
            "nocolor": True,
        }
        apply_shared_runtime_options(options, self.config)

        def try_gallery() -> dict[str, Any] | None:
            # Some gallery posts are shared under /video/ paths; when yt-dlp
            # cannot extract any video there, retry through the gallery parser.
            self._check_cancelled()
            if not (douyin and douyin.kind == "video"):
                return None
            try:
                result = parse_douyin_gallery(
                    normalized_url, self.config, aweme_id=douyin.aweme_id
                )
                self._check_cancelled()
                return result
            except GalleryError:
                return None

        cookie_fallback = False
        self._check_cancelled()
        try:
            with yt_dlp.YoutubeDL(options) as ydl:
                raw = ydl.extract_info(normalized_url, download=False)
        except Exception as exc:
            self._check_cancelled()
            has_cookies = "cookiefile" in options or "cookiesfrombrowser" in options
            if not has_cookies or not is_cookie_session_error(exc):
                gallery = try_gallery()
                if gallery is not None:
                    return gallery
                raise RuntimeError(clean_ydl_error(exc)) from exc

            anonymous_options = dict(options)
            anonymous_options.pop("cookiefile", None)
            anonymous_options.pop("cookiesfrombrowser", None)
            try:
                with yt_dlp.YoutubeDL(anonymous_options) as ydl:
                    raw = ydl.extract_info(normalized_url, download=False)
                cookie_fallback = True
            except Exception as fallback_exc:
                self._check_cancelled()
                gallery = try_gallery()
                if gallery is not None:
                    return gallery
                raise RuntimeError(clean_ydl_error(fallback_exc)) from fallback_exc
        if raw.get("entries"):
            raw = next((entry for entry in raw["entries"] if entry), raw)
        self._check_cancelled()
        result = self._normalize(raw, normalized_url)
        result["cookie_fallback"] = cookie_fallback
        return result

    @staticmethod
    def _normalize(info: dict[str, Any], original_url: str) -> dict[str, Any]:
        formats: list[dict[str, Any]] = []
        seen: set[tuple[Any, ...]] = set()
        for item in info.get("formats") or []:
            height = item.get("height")
            if not height and item.get("vcodec") == "none":
                continue
            simplified = {
                "format_id": str(item.get("format_id", "")),
                "height": height,
                "width": item.get("width"),
                "fps": item.get("fps"),
                "ext": item.get("ext", ""),
                "filesize": item.get("filesize") or item.get("filesize_approx") or 0,
                "vcodec": item.get("vcodec", ""),
                "acodec": item.get("acodec", ""),
                "note": item.get("format_note", ""),
            }
            key = (simplified["height"], simplified["fps"], simplified["ext"], simplified["vcodec"])
            if key not in seen:
                seen.add(key)
                formats.append(simplified)
        formats.sort(key=lambda item: (item.get("height") or 0, item.get("fps") or 0), reverse=True)

        thumbnails = info.get("thumbnails") or []
        thumbnail = info.get("thumbnail") or (thumbnails[-1].get("url", "") if thumbnails else "")
        extractor = str(info.get("extractor_key") or info.get("extractor") or "Other")
        return {
            "id": str(info.get("id", "")),
            "title": str(info.get("title") or "未命名视频"),
            "uploader": str(info.get("uploader") or info.get("channel") or "未知作者"),
            "duration": info.get("duration"),
            "upload_date": str(info.get("upload_date") or ""),
            "description": str(info.get("description") or ""),
            "thumbnail": thumbnail,
            "webpage_url": str(info.get("webpage_url") or original_url),
            "original_url": original_url,
            "site": extractor,
            "formats": formats,
            "estimated_size": max((int(fmt.get("filesize") or 0) for fmt in formats), default=0),
            "best_height": max((int(fmt.get("height") or 0) for fmt in formats), default=0),
        }

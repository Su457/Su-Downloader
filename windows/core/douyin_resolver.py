from __future__ import annotations

import json
import logging
import os
import re
import shutil
import subprocess
import threading
import time
from dataclasses import dataclass, field
from datetime import datetime
from fractions import Fraction
from pathlib import Path
from typing import Any, Literal
from urllib.parse import urlsplit

from core.formatter import apply_network_options


logger = logging.getLogger("su_downloader")

VIDEO_ID_RE = re.compile(
    r"(?:douyin\.com/(?:video|note)/|[?&]modal_id=)(\d+)", re.IGNORECASE
)
USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
)

PLAYER_DATA_SCRIPT = r"""
() => {
  const info = window.player?.config?.awemeInfo;
  const video = info?.video;
  if (!info || !video) {
    throw new Error("Douyin player data is not ready");
  }

  const urlsFrom = (playAddr) => {
    const result = [];
    const append = (value) => {
      if (typeof value === "string" && /^https?:\/\//i.test(value)) {
        result.push(value);
      } else if (value && typeof value.src === "string") {
        append(value.src);
      }
    };
    if (Array.isArray(playAddr)) {
      playAddr.forEach(append);
    } else if (playAddr && Array.isArray(playAddr.urlList)) {
      playAddr.urlList.forEach(append);
    } else {
      append(playAddr);
    }
    return [...new Set(result)];
  };

  const simplify = (item) => ({
    // Video entries use playAddr; some audio entries expose urlList directly.
    urls: urlsFrom(item?.playAddr || item?.urlList || item?.playApi),
    width: Number(item?.width || 0),
    height: Number(item?.height || 0),
    fps: Number(item?.fps || 0),
    bitrate: Number(item?.realBitrate || item?.bitRate || 0),
    filesize: Number(item?.dataSize || item?.size || 0),
    isH265: Boolean(item?.isH265),
    format: String(item?.format || item?.videoFormat || ""),
    gearName: String(item?.gearName || ""),
    sampleRate: Number(item?.audioSampleRate || 0),
    channels: Number(item?.audioChannels || 0),
  });

  const covers = [
    ...urlsFrom(video.cover),
    ...urlsFrom(video.originCover),
    ...urlsFrom(video.dynamicCover),
  ];
  return {
    id: String(info.awemeId || info.groupId || ""),
    title: String(info.desc || document.title || "Douyin video"),
    author: String(info.authorInfo?.nickname || info.authorInfo?.name || ""),
    durationMs: Number(video.duration || 0),
    createTime: Number(info.createTime || 0),
    thumbnail: String(covers[0] || ""),
    videos: (video.bitRateList || []).map(simplify),
    audios: (video.bitRateAudioList || []).map(simplify),
  };
}
"""


class ResolverError(RuntimeError):
    """A recoverable failure while reading Douyin's desktop web player."""


class ResolverCancelled(RuntimeError):
    """Raised when the owning parse worker requests cancellation."""


@dataclass(frozen=True, slots=True)
class MediaStream:
    media_type: Literal["video", "audio"]
    label: str
    codec: str
    codec_tag: str
    urls: tuple[str, ...] = field(repr=False)
    width: int | None = None
    height: int | None = None
    fps: float | None = None
    bitrate: int | None = None
    filesize: int | None = None
    sample_rate: int | None = None
    channels: int | None = None

    @property
    def url(self) -> str:
        if not self.urls:
            raise ValueError(f"{self.media_type} stream has no URL")
        return self.urls[0]


@dataclass(frozen=True, slots=True)
class ResolvedMedia:
    video_id: str
    title: str
    author: str
    duration: float | None
    webpage_url: str
    thumbnail: str
    upload_date: str
    video_stream: MediaStream
    audio_stream: MediaStream
    candidate_count: int
    ydl_formats: tuple[dict[str, Any], ...] = field(repr=False)

    @property
    def uses_muxed_source(self) -> bool:
        return self.video_stream.url == self.audio_stream.url

    def as_ydl_info(self) -> dict[str, Any]:
        """Return a transparent yt-dlp video result backed by web-player URLs."""
        return {
            "_type": "video",
            "id": self.video_id,
            "title": self.title,
            "uploader": self.author,
            "duration": self.duration,
            "upload_date": self.upload_date,
            "thumbnail": self.thumbnail,
            "description": self.title,
            "webpage_url": self.webpage_url,
            "original_url": self.webpage_url,
            "extractor": "DouyinWeb",
            "extractor_key": "DouyinWeb",
            "formats": [dict(item) for item in self.ydl_formats],
        }

    def as_parser_info(self, original_url: str) -> dict[str, Any]:
        formats: list[dict[str, Any]] = []
        for item in self.ydl_formats:
            if item.get("vcodec") == "none":
                continue
            height = _positive_int(item.get("height"))
            fps = _positive_float(item.get("fps"))
            codec = str(item.get("vcodec") or "")
            note = " ".join(
                part
                for part in (
                    f"{height}P" if height else "",
                    f"{fps:g}fps" if fps else "",
                    codec.upper() if codec else "",
                )
                if part
            )
            formats.append(
                {
                    "format_id": str(item.get("format_id") or ""),
                    "height": height,
                    "width": _positive_int(item.get("width")),
                    "fps": fps,
                    "ext": str(item.get("ext") or "mp4"),
                    "filesize": _positive_int(item.get("filesize")) or 0,
                    "vcodec": codec,
                    "acodec": str(item.get("acodec") or "none"),
                    "note": note,
                }
            )
        formats.sort(
            key=lambda item: (
                int(item.get("height") or 0),
                float(item.get("fps") or 0),
                int(item.get("filesize") or 0),
            ),
            reverse=True,
        )
        audio_size = max(
            (
                int(item.get("filesize") or 0)
                for item in self.ydl_formats
                if item.get("vcodec") == "none"
            ),
            default=0,
        )
        return {
            "id": self.video_id,
            "title": self.title,
            "uploader": self.author or "未知作者",
            "duration": self.duration,
            "upload_date": self.upload_date,
            "description": self.title,
            "thumbnail": self.thumbnail,
            "webpage_url": self.webpage_url,
            "original_url": original_url,
            "site": "DouyinWeb",
            "formats": formats,
            "estimated_size": (formats[0].get("filesize", 0) if formats else 0)
            + audio_size,
            "best_height": max(
                (int(item.get("height") or 0) for item in formats), default=0
            ),
            "cookie_fallback": False,
            "douyin_hd": True,
            "douyin_hd_source": self.as_ydl_info(),
        }


def extract_video_id(url: str) -> str:
    match = VIDEO_ID_RE.search(url)
    return match.group(1) if match else ""


def select_video_candidate(
    candidates: list[dict[str, Any]],
    *,
    quality: str = "best",
    fps: int | None = None,
) -> dict[str, Any]:
    usable = [item for item in candidates if item.get("urls")]
    if not usable:
        raise ResolverError("网页播放器没有返回可下载的视频地址")

    if quality != "best":
        try:
            target_height = int(quality)
        except ValueError as exc:
            raise ResolverError(f"无效清晰度：{quality}") from exc
        accepted_heights = {target_height, 576} if target_height == 540 else {target_height}
        usable = [
            item for item in usable if int(item.get("height") or 0) in accepted_heights
        ]
        if not usable:
            available = sorted(
                {int(item.get("height") or 0) for item in candidates if item.get("height")},
                reverse=True,
            )
            raise ResolverError(
                f"网页没有提供 {target_height}P；可用清晰度："
                + ", ".join(f"{height}P" for height in available)
            )

    if fps is not None:
        fps_matches = [
            item for item in usable if round(float(item.get("fps") or 0)) == fps
        ]
        if not fps_matches:
            available_fps = sorted(
                {round(float(item.get("fps") or 0)) for item in usable if item.get("fps")},
                reverse=True,
            )
            raise ResolverError(
                f"所选清晰度没有 {fps}fps；可用帧率："
                + ", ".join(f"{value}fps" for value in available_fps)
            )
        usable = fps_matches

    return max(
        usable,
        key=lambda item: (
            int(item.get("width") or 0) * int(item.get("height") or 0),
            float(item.get("fps") or 0),
            bool(item.get("isH265")),
            int(item.get("bitrate") or 0),
        ),
    )


def select_audio_candidate(candidates: list[dict[str, Any]]) -> dict[str, Any] | None:
    usable = [item for item in candidates if item.get("urls")]
    return max(usable, key=lambda item: int(item.get("bitrate") or 0)) if usable else None


def _fraction_to_float(value: object) -> float | None:
    text = str(value or "").strip()
    if not text or text == "0/0":
        return None
    try:
        return float(Fraction(text))
    except (ValueError, ZeroDivisionError):
        return None


def _positive_int(value: object) -> int | None:
    try:
        parsed = int(value or 0)
    except (TypeError, ValueError):
        return None
    return parsed or None


def _positive_float(value: object) -> float | None:
    try:
        parsed = float(value or 0)
    except (TypeError, ValueError):
        return None
    return parsed or None


def _ffmpeg_executable(config: dict[str, Any], name: str) -> str:
    configured = str(config.get("advanced", {}).get("ffmpeg_location", "") or "").strip()
    if not configured:
        return name
    path = Path(configured).expanduser()
    if path.name.lower() in {"ffmpeg.exe", "ffprobe.exe", "ffmpeg", "ffprobe"}:
        suffix = path.suffix
        return str(path.with_name(f"{name}{suffix}"))
    if path.is_dir() or not path.suffix:
        return str(path / f"{name}.exe")
    return name


class DouyinResolver:
    """Resolve HD formats exposed by Douyin's desktop web player."""

    def __init__(
        self,
        config: dict[str, Any] | None = None,
        *,
        cancel_event: threading.Event | None = None,
        cookies: str | Path | None = None,
        browser_executable: str | Path | None = None,
        headed: bool = False,
        timeout: float = 45.0,
        ffprobe: str | Path | None = None,
        quality: str = "best",
        fps: int | None = None,
    ) -> None:
        self.config = config or {}
        self.cancel_event = cancel_event
        self.cookies = Path(cookies).expanduser().resolve() if cookies else None
        self.browser_executable = (
            Path(browser_executable).expanduser().resolve() if browser_executable else None
        )
        self.headed = headed
        self.timeout = timeout
        self.ffprobe = str(ffprobe or _ffmpeg_executable(self.config, "ffprobe"))
        self.quality = quality
        self.fps = fps

    def _check_cancelled(self) -> None:
        if self.cancel_event and self.cancel_event.is_set():
            raise ResolverCancelled("解析已取消")

    def resolve(self, url: str) -> ResolvedMedia:
        self._check_cancelled()
        if not url.lower().startswith(("https://", "http://")) or "douyin.com" not in url.lower():
            raise ResolverError("请输入有效的抖音网页 URL")

        initial_id = extract_video_id(url)
        logger.info("[Douyin] 解析视频ID：%s", initial_id or "等待网页返回")
        payload, final_url = self._read_player_data(url)
        self._check_cancelled()
        video_id = str(payload.get("id") or extract_video_id(final_url) or initial_id)
        if not video_id:
            raise ResolverError("无法从网页播放器数据中确定视频 ID")
        if video_id != initial_id:
            logger.info("[Douyin] 网页返回视频ID：%s", video_id)

        videos = list(payload.get("videos") or [])
        audios = list(payload.get("audios") or [])
        choices = sorted(
            {
                (int(item.get("height") or 0), round(float(item.get("fps") or 0)))
                for item in videos
                if item.get("urls") and item.get("height") and item.get("fps")
            },
            reverse=True,
        )
        if choices:
            logger.info(
                "[Resolver] 可选清晰度：%s",
                ", ".join(f"{height}P@{fps}fps" for height, fps in choices),
            )
        video_candidate = select_video_candidate(videos, quality=self.quality, fps=self.fps)
        audio_candidate = select_audio_candidate(audios)
        video_urls = tuple(str(item) for item in video_candidate["urls"] if item)
        audio_urls = (
            tuple(str(item) for item in audio_candidate["urls"] if item)
            if audio_candidate
            else video_urls
        )

        video_probe = self._probe(video_urls[0], final_url)
        self._check_cancelled()
        audio_probe = (
            video_probe if audio_urls[0] == video_urls[0] else self._probe(audio_urls[0], final_url)
        )
        video_track = next(
            (item for item in video_probe.get("streams", []) if item.get("codec_type") == "video"),
            None,
        )
        audio_track = next(
            (item for item in audio_probe.get("streams", []) if item.get("codec_type") == "audio"),
            None,
        )
        if not video_track:
            raise ResolverError("目标高清地址中没有找到视频轨道")
        if not audio_track:
            raise ResolverError("目标高清地址中没有找到音频轨道")

        video_codec = str(
            video_track.get("codec_name") or ("hevc" if video_candidate.get("isH265") else "h264")
        )
        video_tag = str(
            video_track.get("codec_tag_string") or ("hvc1" if video_candidate.get("isH265") else "avc1")
        )
        audio_codec = str(audio_track.get("codec_name") or "aac")
        audio_tag = str(audio_track.get("codec_tag_string") or "mp4a")
        measured_fps = _fraction_to_float(video_track.get("avg_frame_rate")) or _fraction_to_float(
            video_track.get("r_frame_rate")
        )
        video_stream = MediaStream(
            media_type="video",
            label=f"media-video-{video_tag or video_codec or 'unknown'}",
            codec=video_codec,
            codec_tag=video_tag,
            urls=video_urls,
            width=_positive_int(video_track.get("width") or video_candidate.get("width")),
            height=_positive_int(video_track.get("height") or video_candidate.get("height")),
            fps=measured_fps or _positive_float(video_candidate.get("fps")),
            bitrate=_positive_int(video_track.get("bit_rate") or video_candidate.get("bitrate")),
            filesize=_positive_int(video_candidate.get("filesize")),
        )
        audio_stream = MediaStream(
            media_type="audio",
            label=f"media-audio-und-{audio_tag or audio_codec or 'unknown'}",
            codec=audio_codec,
            codec_tag=audio_tag,
            urls=audio_urls,
            bitrate=_positive_int(audio_track.get("bit_rate") or (audio_candidate or {}).get("bitrate")),
            filesize=_positive_int((audio_candidate or {}).get("filesize")),
            sample_rate=_positive_int(audio_track.get("sample_rate")),
            channels=_positive_int(audio_track.get("channels")),
        )

        logger.info(
            "[Resolver] 找到 video stream：%s，%sx%s，%s fps，codec=%s/%s",
            video_stream.label,
            video_stream.width or "?",
            video_stream.height or "?",
            f"{video_stream.fps:g}" if video_stream.fps else "?",
            video_stream.codec or "?",
            video_stream.codec_tag or "?",
        )
        logger.info(
            "[Resolver] 找到 audio stream：%s，codec=%s/%s，%s Hz",
            audio_stream.label,
            audio_stream.codec or "?",
            audio_stream.codec_tag or "?",
            audio_stream.sample_rate or "?",
        )

        title = str(payload.get("title") or "Douyin video")
        author = str(payload.get("author") or "")
        duration = (float(payload.get("durationMs") or 0) / 1000) or None
        timestamp = _positive_int(payload.get("createTime"))
        upload_date = datetime.fromtimestamp(timestamp).strftime("%Y%m%d") if timestamp else ""
        ydl_formats = self._build_ydl_formats(
            videos,
            audios,
            final_url,
            selected_video=video_stream,
            selected_audio=audio_stream,
        )
        return ResolvedMedia(
            video_id=video_id,
            title=title,
            author=author,
            duration=duration,
            webpage_url=final_url,
            thumbnail=str(payload.get("thumbnail") or ""),
            upload_date=upload_date,
            video_stream=video_stream,
            audio_stream=audio_stream,
            candidate_count=len(videos),
            ydl_formats=ydl_formats,
        )

    def _wait_for_player_data(
        self,
        page: Any,
        timeout_ms: int,
        timeout_error: type[Exception],
    ) -> None:
        deadline = time.monotonic() + timeout_ms / 1000
        last_timeout: Exception | None = None
        while time.monotonic() < deadline:
            self._check_cancelled()
            remaining_ms = max(1, int((deadline - time.monotonic()) * 1000))
            try:
                page.wait_for_function(
                    "window.player?.config?.awemeInfo?.video?.bitRateList?.length > 0",
                    timeout=min(500, remaining_ms),
                )
                return
            except timeout_error as exc:
                last_timeout = exc
        self._check_cancelled()
        if last_timeout:
            raise last_timeout
        raise ResolverError("等待抖音网页播放器数据超时")

    def _build_ydl_formats(
        self,
        videos: list[dict[str, Any]],
        audios: list[dict[str, Any]],
        webpage_url: str,
        *,
        selected_video: MediaStream,
        selected_audio: MediaStream,
    ) -> tuple[dict[str, Any], ...]:
        headers = {"User-Agent": USER_AGENT, "Referer": webpage_url}
        formats: list[dict[str, Any]] = []
        separate_audio = any(item.get("urls") for item in audios)
        for index, item in enumerate(videos, start=1):
            urls = [str(url) for url in item.get("urls") or [] if url]
            if not urls:
                continue
            height = _positive_int(item.get("height"))
            fps = _positive_float(item.get("fps"))
            is_h265 = bool(item.get("isH265"))
            codec = "hevc" if is_h265 else "h264"
            if urls[0] == selected_video.url:
                codec = selected_video.codec or codec
            formats.append(
                {
                    "format_id": f"douyin-v-{height or 0}p-{round(fps or 0)}fps-{index}",
                    "format_note": str(item.get("gearName") or "Douyin web HD"),
                    "url": urls[0],
                    "ext": "mp4",
                    "protocol": urlsplit(urls[0]).scheme or "https",
                    "width": _positive_int(item.get("width")),
                    "height": height,
                    "fps": fps,
                    "tbr": (_positive_int(item.get("bitrate")) or 0) / 1000 or None,
                    "filesize": _positive_int(item.get("filesize")),
                    "vcodec": codec,
                    "acodec": "none" if separate_audio else selected_audio.codec or "aac",
                    "http_headers": dict(headers),
                }
            )
        for index, item in enumerate(audios, start=1):
            urls = [str(url) for url in item.get("urls") or [] if url]
            if not urls:
                continue
            codec = selected_audio.codec or "aac"
            formats.append(
                {
                    "format_id": f"douyin-a-{_positive_int(item.get('bitrate')) or 0}-{index}",
                    "format_note": "Douyin web audio",
                    "url": urls[0],
                    "ext": "m4a",
                    "protocol": urlsplit(urls[0]).scheme or "https",
                    "abr": (_positive_int(item.get("bitrate")) or 0) / 1000 or None,
                    "filesize": _positive_int(item.get("filesize")),
                    "asr": _positive_int(item.get("sampleRate")) or selected_audio.sample_rate,
                    "vcodec": "none",
                    "acodec": codec,
                    "http_headers": dict(headers),
                }
            )
        if not formats:
            raise ResolverError("网页播放器没有返回可交给下载器的媒体格式")
        return tuple(formats)

    def _read_player_data(self, url: str) -> tuple[dict[str, Any], str]:
        self._check_cancelled()
        try:
            from playwright.sync_api import TimeoutError as PlaywrightTimeoutError
            from playwright.sync_api import sync_playwright
        except ImportError as exc:
            raise ResolverError("缺少 Playwright，请先安装 requirements.txt") from exc

        executable = self._find_browser_executable()
        timeout_ms = max(1, int(self.timeout * 1000))
        logger.info("[Resolver] 启动浏览器读取抖音网页播放器数据")
        try:
            with sync_playwright() as playwright:
                launch_options: dict[str, Any] = {
                    "headless": not self.headed,
                    "args": [
                        "--autoplay-policy=no-user-gesture-required",
                        "--disable-blink-features=AutomationControlled",
                    ],
                }
                if executable:
                    launch_options["executable_path"] = str(executable)
                proxy = self._playwright_proxy()
                if proxy:
                    launch_options["proxy"] = proxy
                browser = playwright.chromium.launch(**launch_options)
                try:
                    attempts: list[tuple[str, list[dict[str, Any]], int]] = [
                        ("匿名", [], timeout_ms)
                    ]
                    last_error: Exception | None = None
                    for index, (label, attempt_cookies, attempt_timeout) in enumerate(attempts):
                        self._check_cancelled()
                        context = browser.new_context(
                            locale="zh-CN",
                            viewport={"width": 1440, "height": 900},
                            user_agent=USER_AGENT,
                        )
                        try:
                            if attempt_cookies:
                                context.add_cookies(attempt_cookies)
                                logger.info(
                                    "[Resolver] 已载入 %d 个抖音 Cookie",
                                    len(attempt_cookies),
                                )
                            else:
                                logger.info("[Resolver] 优先使用匿名页面解析")
                            page = context.new_page()
                            page.goto(
                                url,
                                wait_until="domcontentloaded",
                                timeout=attempt_timeout,
                            )
                            self._check_cancelled()
                            self._wait_for_player_data(
                                page,
                                attempt_timeout,
                                PlaywrightTimeoutError,
                            )
                            self._check_cancelled()
                            payload = page.evaluate(PLAYER_DATA_SCRIPT)
                            if not isinstance(payload, dict):
                                raise ValueError("播放器返回了无法识别的数据")
                            final_url = page.url
                            break
                        except ResolverCancelled:
                            raise
                        except Exception as exc:
                            self._check_cancelled()
                            last_error = exc
                            if label == "匿名":
                                fallback_cookies = self._load_cookies()
                                self._check_cancelled()
                                if fallback_cookies:
                                    attempts.append(
                                        (
                                            "Cookie",
                                            fallback_cookies,
                                            min(timeout_ms, 30_000),
                                        )
                                    )
                            if index + 1 >= len(attempts):
                                raise
                            logger.warning(
                                "[Resolver] %s 页面未返回播放器数据，切换 %s 页面：%s",
                                label,
                                attempts[index + 1][0],
                                exc,
                            )
                        finally:
                            context.close()
                    else:
                        if last_error:
                            raise last_error
                        raise ResolverError("没有可用的抖音网页解析方式")
                finally:
                    browser.close()
        except ResolverCancelled:
            raise
        except PlaywrightTimeoutError as exc:
            raise ResolverError(
                "等待抖音网页播放器数据超时；可重试或在设置中配置抖音 Cookie"
            ) from exc
        except ResolverError:
            raise
        except Exception as exc:
            raise ResolverError(f"读取抖音网页播放器失败：{exc}") from exc

        if not isinstance(payload, dict):
            raise ResolverError("抖音网页播放器返回了无法识别的数据")
        logger.info("[Resolver] 网页返回 %d 个视频清晰度候选", len(payload.get("videos") or []))
        return payload, final_url

    def _load_cookies(self) -> list[dict[str, Any]]:
        try:
            import yt_dlp
        except ImportError:
            return []
        options: dict[str, Any] = {"quiet": True, "no_warnings": True}
        apply_network_options(options, self.config)
        if self.cookies:
            options["cookiefile"] = str(self.cookies)
            options.pop("cookiesfrombrowser", None)
        if "cookiefile" not in options and "cookiesfrombrowser" not in options:
            return []
        try:
            with yt_dlp.YoutubeDL(options) as ydl:
                jar = ydl.cookiejar
                now = time.time()
                result: list[dict[str, Any]] = []
                for cookie in jar:
                    if "douyin.com" not in str(cookie.domain).lower():
                        continue
                    if cookie.expires and cookie.expires <= now:
                        continue
                    item: dict[str, Any] = {
                        "name": str(cookie.name or ""),
                        "value": str(cookie.value or ""),
                        "domain": str(cookie.domain),
                        "path": str(cookie.path or "/"),
                        "secure": bool(cookie.secure),
                    }
                    if cookie.expires:
                        item["expires"] = float(cookie.expires)
                    result.append(item)
                return result
        except Exception as exc:
            logger.warning("[Resolver] 抖音 Cookie 加载失败，将尝试匿名解析：%s", exc)
            return []

    def _playwright_proxy(self) -> dict[str, str] | None:
        network = self.config.get("network", {}) or {}
        raw = str(network.get("proxy_url") or "").strip()
        if not network.get("proxy_enabled") or not raw:
            return None
        if "://" not in raw:
            raw = f"{str(network.get('proxy_type') or 'http').lower()}://{raw}"
        parsed = urlsplit(raw)
        if not parsed.hostname:
            return None
        host = f"[{parsed.hostname}]" if ":" in parsed.hostname else parsed.hostname
        server = f"{parsed.scheme}://{host}"
        if parsed.port:
            server += f":{parsed.port}"
        result = {"server": server}
        if parsed.username:
            result["username"] = parsed.username
        if parsed.password:
            result["password"] = parsed.password
        return result

    def _find_browser_executable(self) -> Path | None:
        if self.browser_executable:
            if not self.browser_executable.is_file():
                raise ResolverError(f"浏览器程序不存在：{self.browser_executable}")
            return self.browser_executable

        configured = os.environ.get("DOUYIN_BROWSER_EXECUTABLE", "").strip()
        candidates: list[Path] = [Path(configured)] if configured else []
        for variable in ("PROGRAMFILES", "PROGRAMFILES(X86)", "LOCALAPPDATA"):
            root = os.environ.get(variable)
            if not root:
                continue
            candidates.extend(
                (
                    Path(root) / "Google/Chrome/Application/chrome.exe",
                    Path(root) / "Microsoft/Edge/Application/msedge.exe",
                )
            )
        for command in ("chrome", "msedge"):
            located = shutil.which(command)
            if located:
                candidates.append(Path(located))
        return next((item for item in candidates if item.is_file()), None)

    def _probe(self, media_url: str, webpage_url: str) -> dict[str, Any]:
        self._check_cancelled()
        command = [
            self.ffprobe,
            "-v",
            "error",
            "-user_agent",
            USER_AGENT,
            "-headers",
            f"Referer: {webpage_url}\r\n",
            "-show_entries",
            (
                "stream=index,codec_name,codec_tag_string,codec_type,width,height,"
                "r_frame_rate,avg_frame_rate,sample_rate,channels,bit_rate"
            ),
            "-of",
            "json",
            media_url,
        ]
        try:
            process = subprocess.Popen(
                command,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
                encoding="utf-8",
                errors="replace",
            )
        except FileNotFoundError as exc:
            raise ResolverError("找不到 ffprobe，请安装 FFmpeg 或在设置中指定路径") from exc

        deadline = time.monotonic() + max(30.0, self.timeout)
        while process.poll() is None:
            if self.cancel_event:
                if self.cancel_event.wait(0.1):
                    process.terminate()
                    try:
                        process.wait(timeout=2)
                    except subprocess.TimeoutExpired:
                        process.kill()
                        process.wait()
                    raise ResolverCancelled("解析已取消")
            else:
                time.sleep(0.1)
            if time.monotonic() >= deadline:
                process.kill()
                process.wait()
                raise ResolverError("ffprobe 检查网页高清资源超时")
        stdout, stderr = process.communicate()
        if process.returncode != 0:
            detail = stderr.strip().splitlines()[-1] if stderr.strip() else "未知错误"
            raise ResolverError(f"ffprobe 无法读取网页高清资源：{detail}")
        try:
            return json.loads(stdout)
        except json.JSONDecodeError as exc:
            raise ResolverError("ffprobe 返回了无效 JSON") from exc

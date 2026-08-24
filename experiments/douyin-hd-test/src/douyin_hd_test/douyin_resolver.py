from __future__ import annotations

import http.cookiejar
import json
import logging
import os
import re
import shutil
import subprocess
import time
from fractions import Fraction
from pathlib import Path
from typing import Any

from .models import MediaStream, ResolvedMedia


logger = logging.getLogger("douyin_hd_test")

VIDEO_ID_RE = re.compile(r"(?:douyin\.com/(?:video|note)/|[?&]modal_id=)(\d+)", re.IGNORECASE)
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
    urls: urlsFrom(item?.playAddr),
    width: Number(item?.width || 0),
    height: Number(item?.height || 0),
    fps: Number(item?.fps || 0),
    bitrate: Number(item?.realBitrate || item?.bitRate || 0),
    filesize: Number(item?.dataSize || 0),
    isH265: Boolean(item?.isH265),
    format: String(item?.format || item?.videoFormat || ""),
    gearName: String(item?.gearName || ""),
    sampleRate: Number(item?.audioSampleRate || 0),
    channels: Number(item?.audioChannels || 0),
  });

  return {
    id: String(info.awemeId || info.groupId || ""),
    title: String(info.desc || document.title || "Douyin video"),
    author: String(info.authorInfo?.nickname || info.authorInfo?.name || ""),
    durationMs: Number(video.duration || 0),
    videos: (video.bitRateList || []).map(simplify),
    audios: (video.bitRateAudioList || []).map(simplify),
  };
}
"""


class ResolverError(RuntimeError):
    pass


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
        usable = [item for item in usable if int(item.get("height") or 0) == target_height]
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
        fps_matches = [item for item in usable if round(float(item.get("fps") or 0)) == fps]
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
    if not usable:
        return None
    return max(usable, key=lambda item: int(item.get("bitrate") or 0))


def _fraction_to_float(value: object) -> float | None:
    text = str(value or "").strip()
    if not text or text == "0/0":
        return None


def _positive_int(value: object) -> int | None:
    try:
        parsed = int(value or 0)
    except (TypeError, ValueError):
        return None
    return parsed or None
    try:
        return float(Fraction(text))
    except (ValueError, ZeroDivisionError):
        return None


class DouyinResolver:
    """Resolve the formats exposed by Douyin's desktop web player."""

    def __init__(
        self,
        *,
        cookies: str | Path | None = None,
        browser_executable: str | Path | None = None,
        headed: bool = False,
        timeout: float = 45.0,
        ffprobe: str | Path = "ffprobe",
        quality: str = "best",
        fps: int | None = None,
    ) -> None:
        self.cookies = Path(cookies).expanduser().resolve() if cookies else None
        self.browser_executable = (
            Path(browser_executable).expanduser().resolve() if browser_executable else None
        )
        self.headed = headed
        self.timeout = timeout
        self.ffprobe = str(ffprobe)
        self.quality = quality
        self.fps = fps

    def resolve(self, url: str) -> ResolvedMedia:
        if not url.lower().startswith(("https://", "http://")) or "douyin.com" not in url.lower():
            raise ResolverError("请输入有效的抖音网页 URL")

        initial_id = extract_video_id(url)
        logger.info("[Douyin] 解析视频ID：%s", initial_id or "等待网页返回")
        payload, final_url = self._read_player_data(url)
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
        video_candidate = select_video_candidate(
            videos,
            quality=self.quality,
            fps=self.fps,
        )
        audio_candidate = select_audio_candidate(audios)

        video_urls = tuple(str(item) for item in video_candidate["urls"] if item)
        audio_urls = (
            tuple(str(item) for item in audio_candidate["urls"] if item)
            if audio_candidate
            else video_urls
        )

        video_probe = self._probe(video_urls[0], final_url)
        audio_probe = video_probe if audio_urls[0] == video_urls[0] else self._probe(audio_urls[0], final_url)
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

        video_codec = str(video_track.get("codec_name") or ("hevc" if video_candidate.get("isH265") else ""))
        video_tag = str(video_track.get("codec_tag_string") or ("hvc1" if video_candidate.get("isH265") else ""))
        audio_codec = str(audio_track.get("codec_name") or "")
        audio_tag = str(audio_track.get("codec_tag_string") or "")
        fps = _fraction_to_float(video_track.get("avg_frame_rate")) or _fraction_to_float(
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
            fps=fps or float(video_candidate.get("fps") or 0) or None,
            bitrate=_positive_int(video_track.get("bit_rate") or video_candidate.get("bitrate")),
            filesize=_positive_int(video_candidate.get("filesize")),
        )
        audio_stream = MediaStream(
            media_type="audio",
            label=f"media-audio-und-{audio_tag or audio_codec or 'unknown'}",
            codec=audio_codec,
            codec_tag=audio_tag,
            urls=audio_urls,
            bitrate=_positive_int(
                audio_track.get("bit_rate") or (audio_candidate or {}).get("bitrate")
            ),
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

        return ResolvedMedia(
            video_id=video_id,
            title=str(payload.get("title") or "Douyin video"),
            author=str(payload.get("author") or ""),
            duration=(float(payload.get("durationMs") or 0) / 1000) or None,
            webpage_url=final_url,
            video_stream=video_stream,
            audio_stream=audio_stream,
            candidate_count=len(videos),
        )

    def _read_player_data(self, url: str) -> tuple[dict[str, Any], str]:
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
                browser = playwright.chromium.launch(**launch_options)
                try:
                    context = browser.new_context(
                        locale="zh-CN",
                        viewport={"width": 1440, "height": 900},
                        user_agent=USER_AGENT,
                    )
                    cookies = self._load_cookies()
                    if cookies:
                        context.add_cookies(cookies)
                        logger.info("[Resolver] 已载入 %d 个抖音 Cookie", len(cookies))
                    page = context.new_page()
                    page.goto(url, wait_until="domcontentloaded", timeout=timeout_ms)
                    page.wait_for_function(
                        "window.player?.config?.awemeInfo?.video?.bitRateList?.length > 0",
                        timeout=timeout_ms,
                    )
                    payload = page.evaluate(PLAYER_DATA_SCRIPT)
                    final_url = page.url
                finally:
                    browser.close()
        except PlaywrightTimeoutError as exc:
            raise ResolverError(
                "等待抖音网页播放器数据超时；可重试、传入 --cookies，或用 --headed 排查验证页"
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
        if not self.cookies:
            return []
        if not self.cookies.is_file():
            raise ResolverError(f"Cookie 文件不存在：{self.cookies}")

        jar = http.cookiejar.MozillaCookieJar(str(self.cookies))
        try:
            jar.load(ignore_discard=True, ignore_expires=True)
        except (OSError, http.cookiejar.LoadError) as exc:
            raise ResolverError(f"无法读取 Netscape Cookie 文件：{exc}") from exc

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

    def _find_browser_executable(self) -> Path | None:
        if self.browser_executable:
            if not self.browser_executable.is_file():
                raise ResolverError(f"浏览器程序不存在：{self.browser_executable}")
            return self.browser_executable

        configured = os.environ.get("DOUYIN_BROWSER_EXECUTABLE", "").strip()
        candidates: list[Path] = [Path(configured)] if configured else []
        for variable, suffix in (
            ("PROGRAMFILES", "Google/Chrome/Application/chrome.exe"),
            ("PROGRAMFILES(X86)", "Microsoft/Edge/Application/msedge.exe"),
            ("LOCALAPPDATA", "Google/Chrome/Application/chrome.exe"),
            ("LOCALAPPDATA", "Microsoft/Edge/Application/msedge.exe"),
        ):
            root = os.environ.get(variable)
            if root:
                candidates.append(Path(root) / suffix)
        for command in ("chrome", "msedge"):
            located = shutil.which(command)
            if located:
                candidates.append(Path(located))
        return next((item for item in candidates if item.is_file()), None)

    def _probe(self, media_url: str, webpage_url: str) -> dict[str, Any]:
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
            result = subprocess.run(
                command,
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=max(30.0, self.timeout),
                check=False,
            )
        except FileNotFoundError as exc:
            raise ResolverError("找不到 ffprobe，请安装 FFmpeg 或传入 --ffprobe") from exc
        except subprocess.TimeoutExpired as exc:
            raise ResolverError("ffprobe 检查网页高清资源超时") from exc
        if result.returncode != 0:
            detail = result.stderr.strip().splitlines()[-1] if result.stderr.strip() else "未知错误"
            raise ResolverError(f"ffprobe 无法读取网页高清资源：{detail}")
        try:
            return json.loads(result.stdout)
        except json.JSONDecodeError as exc:
            raise ResolverError("ffprobe 返回了无效 JSON") from exc

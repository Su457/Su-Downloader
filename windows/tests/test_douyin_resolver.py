from __future__ import annotations

import sys
import threading
from pathlib import Path
from types import SimpleNamespace

import pytest

from core.douyin_resolver import (
    DouyinResolver,
    MediaStream,
    PLAYER_DATA_SCRIPT,
    ResolvedMedia,
    ResolverError,
    _ffmpeg_executable,
    _fraction_to_float,
    extract_video_id,
    select_audio_candidate,
    select_video_candidate,
)
from core.downloader import DownloadWorker
from core.formatter import build_ydl_options
from core.models import DownloadTask
from core.parser import ParseCancelled, VideoParser
from ui.download_page import DownloadPage, ParseWorker


def make_resolved() -> ResolvedMedia:
    video = MediaStream(
        media_type="video",
        label="media-video-hvc1",
        codec="hevc",
        codec_tag="hvc1",
        urls=("https://cdn.example/video.mp4",),
        width=3840,
        height=2160,
        fps=60,
        bitrate=12_000_000,
        filesize=120_000_000,
    )
    audio = MediaStream(
        media_type="audio",
        label="media-audio-und-mp4a",
        codec="aac",
        codec_tag="mp4a",
        urls=("https://cdn.example/audio.m4a",),
        bitrate=128_000,
        filesize=2_000_000,
        sample_rate=44_100,
        channels=2,
    )
    return ResolvedMedia(
        video_id="7653784649063524773",
        title="4K Demo",
        author="Creator",
        duration=10.0,
        webpage_url="https://www.douyin.com/video/7653784649063524773",
        thumbnail="https://cdn.example/cover.jpg",
        upload_date="20260825",
        video_stream=video,
        audio_stream=audio,
        candidate_count=2,
        ydl_formats=(
            {
                "format_id": "douyin-v-2160p-60fps-1",
                "url": video.url,
                "ext": "mp4",
                "width": 3840,
                "height": 2160,
                "fps": 60,
                "filesize": 120_000_000,
                "vcodec": "hevc",
                "acodec": "none",
            },
            {
                "format_id": "douyin-v-2160p-30fps-2",
                "url": "https://cdn.example/video-30.mp4",
                "ext": "mp4",
                "width": 3840,
                "height": 2160,
                "fps": 30,
                "filesize": 100_000_000,
                "vcodec": "hevc",
                "acodec": "none",
            },
            {
                "format_id": "douyin-a-128000-1",
                "url": audio.url,
                "ext": "m4a",
                "filesize": 2_000_000,
                "vcodec": "none",
                "acodec": "aac",
            },
        ),
    )


def test_candidate_selection_prefers_resolution_then_highest_fps() -> None:
    candidates = [
        {"urls": ["https://cdn/4k30"], "width": 3840, "height": 2160, "fps": 30},
        {
            "urls": ["https://cdn/4k60"],
            "width": 3840,
            "height": 2160,
            "fps": 60,
            "isH265": True,
        },
        {"urls": ["https://cdn/2k60"], "width": 2560, "height": 1440, "fps": 60},
    ]
    assert select_video_candidate(candidates)["urls"][0] == "https://cdn/4k60"
    assert select_video_candidate(candidates, quality="2160", fps=30)["urls"][0] == (
        "https://cdn/4k30"
    )
    with pytest.raises(ResolverError, match="120fps"):
        select_video_candidate(candidates, quality="2160", fps=120)

    sd_candidates = [
        {"urls": ["https://cdn/576"], "width": 1024, "height": 576, "fps": 30}
    ]
    assert select_video_candidate(sd_candidates, quality="540")["height"] == 576


def test_audio_and_fraction_helpers() -> None:
    assert extract_video_id("https://www.douyin.com/video/7653784649063524773") == (
        "7653784649063524773"
    )
    assert _fraction_to_float("60000/1001") == pytest.approx(59.94005994)
    assert select_audio_candidate(
        [
            {"urls": ["https://cdn/low"], "bitrate": 64_000},
            {"urls": ["https://cdn/high"], "bitrate": 128_000},
        ]
    )["urls"][0] == "https://cdn/high"
    assert _ffmpeg_executable(
        {"advanced": {"ffmpeg_location": "ffmpeg"}}, "ffprobe"
    ) == "ffprobe"


def test_resolved_media_exposes_all_video_choices_to_parser() -> None:
    info = make_resolved().as_parser_info("https://v.douyin.com/share/")
    assert info["douyin_hd"] is True
    assert info["best_height"] == 2160
    assert [item["fps"] for item in info["formats"]] == [60.0, 30.0]
    assert info["estimated_size"] == 122_000_000
    assert len(info["douyin_hd_source"]["formats"]) == 3


def test_ytdlp_selects_highest_fps_and_separate_audio(tmp_path: Path) -> None:
    import yt_dlp

    resolved = make_resolved()
    task = DownloadTask(
        url=resolved.webpage_url,
        title=resolved.title,
        output_dir=str(tmp_path),
        filename="demo",
        quality="best",
        site="DouyinWeb",
    )
    options = build_ydl_options(task, {}, lambda _data: None)
    options["simulate"] = True
    with yt_dlp.YoutubeDL(options) as ydl:
        selected = ydl.process_ie_result(resolved.as_ydl_info(), download=True)

    requested = selected["requested_formats"]
    assert requested[0]["height"] == 2160
    assert requested[0]["fps"] == 60
    assert requested[0]["vcodec"] == "hevc"
    assert requested[1]["acodec"] == "aac"


def test_video_parser_prefers_douyin_web_resolver(monkeypatch) -> None:
    resolved = make_resolved()
    seen: list[str] = []

    class FakeResolver:
        def __init__(self, config: dict, *, cancel_event=None) -> None:
            assert config == {"network": {}}
            assert cancel_event is None

        def resolve(self, url: str) -> ResolvedMedia:
            seen.append(url)
            return resolved

    monkeypatch.setattr("core.parser.DouyinResolver", FakeResolver)
    info = VideoParser({"network": {}}).parse(resolved.webpage_url)
    assert seen == [resolved.webpage_url]
    assert info["site"] == "DouyinWeb"
    assert info["douyin_hd"] is True


def test_anonymous_player_timeout_retries_with_cookie_context(monkeypatch) -> None:
    contexts: list[object] = []

    class FakeTimeout(Exception):
        pass

    class FakePage:
        def __init__(self, should_timeout: bool) -> None:
            self.should_timeout = should_timeout
            self.url = "https://www.douyin.com/video/7653784649063524773"

        def goto(self, *_args, **_kwargs) -> None:
            pass

        def wait_for_function(self, *_args, **_kwargs) -> None:
            if self.should_timeout:
                raise FakeTimeout("player data timeout")

        def evaluate(self, _script: str) -> dict:
            return {"id": "7653784649063524773", "videos": [{"urls": ["https://cdn"]}]}

    class FakeContext:
        def __init__(self, should_timeout: bool) -> None:
            self.cookies: list[dict] = []
            self.page = FakePage(should_timeout)

        def add_cookies(self, cookies: list[dict]) -> None:
            self.cookies.extend(cookies)

        def new_page(self) -> FakePage:
            return self.page

        def close(self) -> None:
            pass

    class FakeBrowser:
        def new_context(self, **_kwargs) -> FakeContext:
            context = FakeContext(should_timeout=not contexts)
            contexts.append(context)
            return context

        def close(self) -> None:
            pass

    class FakeChromium:
        def launch(self, **_kwargs) -> FakeBrowser:
            return FakeBrowser()

    class FakePlaywrightManager:
        def __enter__(self):
            return SimpleNamespace(chromium=FakeChromium())

        def __exit__(self, *_args) -> None:
            pass

    fake_sync_api = SimpleNamespace(
        TimeoutError=FakeTimeout,
        sync_playwright=lambda: FakePlaywrightManager(),
    )
    monkeypatch.setitem(sys.modules, "playwright.sync_api", fake_sync_api)
    resolver = DouyinResolver({}, timeout=0.02)
    monkeypatch.setattr(
        resolver,
        "_load_cookies",
        lambda: [{"name": "sessionid", "value": "old", "domain": ".douyin.com", "path": "/"}],
    )

    payload, _final_url = resolver._read_player_data(
        "https://www.douyin.com/video/7653784649063524773"
    )

    assert payload["id"] == "7653784649063524773"
    assert len(contexts) == 2
    assert not contexts[0].cookies
    assert contexts[1].cookies


def test_anonymous_success_does_not_load_cookies(monkeypatch) -> None:
    contexts: list[object] = []

    class FakeTimeout(Exception):
        pass

    class FakePage:
        url = "https://www.douyin.com/video/7653784649063524773"

        def goto(self, *_args, **_kwargs) -> None:
            pass

        def wait_for_function(self, *_args, **_kwargs) -> None:
            pass

        def evaluate(self, _script: str) -> dict:
            return {"id": "7653784649063524773", "videos": [{"urls": ["https://cdn"]}]}

    class FakeContext:
        def add_cookies(self, _cookies: list[dict]) -> None:
            raise AssertionError("匿名成功时不应载入 Cookie")

        def new_page(self) -> FakePage:
            return FakePage()

        def close(self) -> None:
            pass

    class FakeBrowser:
        def new_context(self, **_kwargs) -> FakeContext:
            context = FakeContext()
            contexts.append(context)
            return context

        def close(self) -> None:
            pass

    class FakeChromium:
        def launch(self, **_kwargs) -> FakeBrowser:
            return FakeBrowser()

    class FakePlaywrightManager:
        def __enter__(self):
            return SimpleNamespace(chromium=FakeChromium())

        def __exit__(self, *_args) -> None:
            pass

    fake_sync_api = SimpleNamespace(
        TimeoutError=FakeTimeout,
        sync_playwright=lambda: FakePlaywrightManager(),
    )
    monkeypatch.setitem(sys.modules, "playwright.sync_api", fake_sync_api)
    resolver = DouyinResolver({}, timeout=0.02)
    monkeypatch.setattr(
        resolver,
        "_load_cookies",
        lambda: (_ for _ in ()).throw(AssertionError("不应读取 Cookie")),
    )

    payload, _final_url = resolver._read_player_data(
        "https://www.douyin.com/video/7653784649063524773"
    )

    assert payload["id"] == "7653784649063524773"
    assert len(contexts) == 1


def test_player_script_reads_direct_audio_url_list() -> None:
    assert "item?.playAddr || item?.urlList || item?.playApi" in PLAYER_DATA_SCRIPT
    assert "item?.dataSize || item?.size" in PLAYER_DATA_SCRIPT


def test_video_parser_honours_preexisting_cancellation() -> None:
    cancel_event = threading.Event()
    cancel_event.set()

    with pytest.raises(ParseCancelled, match="解析已取消"):
        VideoParser({}, cancel_event=cancel_event).parse(
            "https://www.douyin.com/video/7653784649063524773"
        )


def test_parse_worker_emits_cancelled_without_starting_network() -> None:
    worker = ParseWorker("https://www.douyin.com/video/7653784649063524773", {})
    cancelled: list[bool] = []
    failed: list[str] = []
    worker.cancelled.connect(lambda: cancelled.append(True))
    worker.failed.connect(failed.append)

    worker.cancel()
    worker.run()

    assert cancelled == [True]
    assert failed == []


def test_empty_url_requests_parse_cancellation() -> None:
    calls: list[bool] = []

    class FakePage:
        def cancel_parse(self, *, reset_preview: bool = False) -> None:
            calls.append(reset_preview)

    page = FakePage()
    DownloadPage._url_text_changed(page, "https://example.com")
    DownloadPage._url_text_changed(page, "   ")

    assert calls == [True]


def test_download_worker_hands_douyin_formats_to_ytdlp(tmp_path: Path, monkeypatch) -> None:
    calls: list[str] = []
    result_file = tmp_path / "demo.mp4"

    class FakeYoutubeDL:
        def __init__(self, options: dict) -> None:
            self.options = options

        def __enter__(self):
            return self

        def __exit__(self, *_args) -> None:
            return None

        def process_ie_result(self, info: dict, download: bool) -> dict:
            assert download is True
            calls.append("process")
            assert len(info["formats"]) == 3
            result_file.write_bytes(b"merged")
            return {**info, "ext": "mp4"}

        def extract_info(self, _url: str, download: bool) -> dict:
            calls.append("extract")
            raise AssertionError("Douyin HD must not re-enter the normal extractor")

        def prepare_filename(self, _info: dict) -> str:
            return str(result_file)

    monkeypatch.setitem(sys.modules, "yt_dlp", SimpleNamespace(YoutubeDL=FakeYoutubeDL))
    resolved = make_resolved()
    task = DownloadTask(
        url=resolved.webpage_url,
        title=resolved.title,
        output_dir=str(tmp_path),
        filename="demo",
        site="DouyinWeb",
        info=resolved.as_parser_info(resolved.webpage_url),
    )
    worker = DownloadWorker(task, {})
    finished: list[dict] = []
    failed: list[str] = []
    worker.finished.connect(lambda _task_id, result: finished.append(result))
    worker.failed.connect(lambda _task_id, error: failed.append(error))
    worker.run()

    assert calls == ["process"]
    assert not failed
    assert finished[0]["result_path"] == str(result_file)

from __future__ import annotations

from pathlib import Path
import sys
from types import SimpleNamespace

import pytest

from config.settings import ConfigManager
from core.formatter import (
    apply_advanced_options,
    apply_js_runtime_options,
    build_ydl_options,
    clean_ydl_error,
    cleanup_task_artifacts,
    is_cookie_session_error,
    unique_filename,
)
from core.models import DownloadTask
from core.downloader import DownloadWorker
from core.parser import VideoParser, extract_media_url
from core.queue_manager import QueueManager
from database.database import HistoryDatabase
from ui.components import task_detail_text


def test_config_round_trip(tmp_path: Path) -> None:
    manager = ConfigManager(tmp_path / "config.json")
    assert manager.get("download.default_quality") == "best"
    manager.set("download.default_quality", "1080", save=True)
    assert ConfigManager(manager.path).get("download.default_quality") == "1080"


def test_history_add_search_and_delete(tmp_path: Path) -> None:
    database = HistoryDatabase(tmp_path / "history.db")
    record_id = database.add_record(
        {
            "task_id": "task-1",
            "title": "Python 教程",
            "url": "https://example.com/video",
            "result_path": str(tmp_path / "video.mp4"),
            "status": "completed",
        }
    )
    assert database.search("Python")[0]["id"] == record_id
    database.delete(record_id)
    assert database.get(record_id) is None
    database.close()


def test_history_upsert_replaces_retry_rows(tmp_path: Path) -> None:
    database = HistoryDatabase(tmp_path / "history.db")
    task = {
        "task_id": "task-1",
        "title": "Demo",
        "url": "https://example.com/video",
        "status": "completed",
    }
    database.add_record(dict(task))
    task["status"] = "failed"
    task["error"] = "boom"
    database.add_record(dict(task))

    rows = database.search()
    assert len(rows) == 1
    assert rows[0]["status"] == "failed"
    assert rows[0]["error"] == "boom"
    database.close()


def test_rate_limit_option(tmp_path: Path) -> None:
    task = DownloadTask(
        url="https://example.com/video",
        title="Demo",
        output_dir=str(tmp_path),
        filename="demo",
    )
    options = build_ydl_options(
        task, {"download": {"rate_limit": "5M"}}, lambda _data: None
    )
    assert options["ratelimit"] == 5 * 1024**2

    options = build_ydl_options(
        task, {"download": {"rate_limit": "0"}}, lambda _data: None
    )
    assert "ratelimit" not in options

    options = build_ydl_options(
        task, {"download": {"rate_limit": "bogus"}}, lambda _data: None
    )
    assert "ratelimit" not in options


def test_format_options_and_conflict_rename(tmp_path: Path) -> None:
    (tmp_path / "demo.mp4").touch()
    assert unique_filename(tmp_path, "demo", "mp4") == "demo(1)"
    task = DownloadTask(
        url="https://example.com/video",
        title="Demo",
        output_dir=str(tmp_path),
        filename="%(uploader)s-%(title)s",
        quality="1080",
        file_format="mp4",
        subtitle_download=True,
        subtitle_embed=True,
    )
    options = build_ydl_options(task, {"download": {"retries": 2}}, lambda _data: None)
    assert "height<=1080" in options["format"]
    assert options["merge_output_format"] == "mp4"
    assert options["writesubtitles"] is True
    assert any(item["key"] == "FFmpegEmbedSubtitle" for item in options["postprocessors"])
    assert options["paths"]["temp"].endswith(task.task_id)


def test_webm_format_selects_only_native_webm_streams(tmp_path: Path) -> None:
    task = DownloadTask(
        url="https://example.com/video",
        title="Demo",
        output_dir=str(tmp_path),
        filename="demo",
        quality="1080",
        file_format="webm",
    )
    options = build_ydl_options(task, {}, lambda _data: None)
    assert "bv*[ext=webm][height<=1080]" in options["format"]
    assert "ba[ext=webm]" in options["format"]


def test_advanced_options_validation() -> None:
    options: dict = {}
    apply_advanced_options(options, "--embed-thumbnail --add-metadata --limit-rate 2M")
    assert options["writethumbnail"] is True
    assert options["ratelimit"] == 2 * 1024 * 1024
    with pytest.raises(ValueError):
        apply_advanced_options({}, "--unknown-option")


def test_browser_cookie_options_apply_to_downloads(tmp_path: Path) -> None:
    task = DownloadTask(
        url="https://youtube.com/watch?v=test",
        title="Test",
        output_dir=str(tmp_path),
        filename="test",
    )
    options = build_ydl_options(
        task,
        {"network": {"cookies_from_browser": "edge"}},
        lambda _data: None,
    )
    assert options["cookiesfrombrowser"] == ("edge",)


def test_cookie_arguments_and_errors_are_cleaned(tmp_path: Path) -> None:
    cookie_file = tmp_path / "cookies.txt"
    options: dict = {}
    apply_advanced_options(options, f'--cookies "{cookie_file}"')
    assert options["cookiefile"] == str(cookie_file)
    message = clean_ydl_error("\x1b[0;31mERROR:\x1b[0m Sign in to confirm you’re not a bot")
    assert "设置 → 网络与认证" in message
    assert "\x1b" not in message
    assert is_cookie_session_error("ERROR: The page needs to be reloaded")
    assert "视频当前不可用" in clean_ydl_error("ERROR: Video unavailable")
    assert "其他任务或程序占用" in clean_ydl_error("Unable to rename file: [WinError 32]")
    assert "FFmpeg 音视频合并" in clean_ydl_error("Postprocessing: Conversion failed!")
    assert "所选容器可能不支持" in clean_ydl_error(
        "Postprocessing: Error opening output files: Invalid argument"
    )


def test_js_runtime_auto_detection(monkeypatch) -> None:
    monkeypatch.setattr(
        "core.formatter.shutil.which",
        lambda executable: r"C:\\Node\\node.exe" if executable == "node" else None,
    )
    options: dict = {}
    assert apply_js_runtime_options(options) == "node"
    assert options["js_runtimes"] == {"node": {"path": r"C:\\Node\\node.exe"}}


def test_parser_retries_without_rejected_cookie(monkeypatch) -> None:
    calls: list[dict] = []

    class FakeYoutubeDL:
        def __init__(self, options: dict) -> None:
            self.options = options

        def __enter__(self):
            return self

        def __exit__(self, *_args) -> None:
            return None

        def extract_info(self, _url: str, download: bool) -> dict:
            assert download is False
            calls.append(self.options)
            if "cookiefile" in self.options:
                raise RuntimeError("The page needs to be reloaded")
            return {"id": "abc", "title": "Public video", "formats": []}

    monkeypatch.setitem(sys.modules, "yt_dlp", SimpleNamespace(YoutubeDL=FakeYoutubeDL))
    info = VideoParser({"network": {"cookie_file": "cookies.txt"}}).parse(
        "分享：https://youtu.be/abc"
    )
    assert len(calls) == 2
    assert "cookiefile" in calls[0]
    assert "cookiefile" not in calls[1]
    assert info["cookie_fallback"] is True


def test_download_skips_cookie_after_parser_fallback(tmp_path: Path) -> None:
    task = DownloadTask(
        url="https://youtu.be/abc",
        title="Test",
        output_dir=str(tmp_path),
        filename="test",
        info={"cookie_fallback": True},
    )
    options = build_ydl_options(
        task,
        {"network": {"cookie_file": "cookies.txt"}},
        lambda _data: None,
    )
    assert "cookiefile" not in options


def test_cleanup_task_artifacts_removes_owned_files_only(tmp_path: Path) -> None:
    task = DownloadTask(
        url="https://example.com/video",
        title="Demo",
        output_dir=str(tmp_path),
        filename="demo",
    )
    temp_dir = tmp_path / ".su-downloader" / task.task_id
    temp_dir.mkdir(parents=True)
    (temp_dir / "fragment.part").write_bytes(b"partial")
    result = tmp_path / "demo.mp4"
    result.write_bytes(b"final")
    task.result_path = str(result)
    legacy_video = tmp_path / "demo.f401.mp4"
    legacy_audio = tmp_path / "demo.f251.webm"
    legacy_temp = tmp_path / "demo.temp.mkv"
    unrelated = tmp_path / "another-video.mp4"
    for path in (legacy_video, legacy_audio, legacy_temp, unrelated):
        path.write_bytes(b"data")

    assert cleanup_task_artifacts(task) == []
    assert not temp_dir.exists()
    assert not result.exists()
    assert not legacy_video.exists()
    assert not legacy_audio.exists()
    assert not legacy_temp.exists()
    assert unrelated.exists()


def test_queue_renames_concurrent_same_output(tmp_path: Path) -> None:
    database = HistoryDatabase(Path(":memory:"))
    queue = QueueManager(lambda: {}, database, max_concurrent=2)
    first = DownloadTask(
        url="https://example.com/1",
        title="Demo",
        output_dir=str(tmp_path),
        filename="same-name",
        status="downloading",
    )
    second = DownloadTask(
        url="https://example.com/2",
        title="Demo",
        output_dir=str(tmp_path),
        filename="same-name",
    )
    queue.tasks[first.task_id] = first
    queue.tasks[second.task_id] = second
    queue._ensure_unique_filename(second)
    assert second.filename == "same-name(1)"
    database.close()


def test_queue_remove_cleans_files_and_task_history(tmp_path: Path) -> None:
    database = HistoryDatabase(Path(":memory:"))
    queue = QueueManager(lambda: {}, database, max_concurrent=1)
    task = DownloadTask(
        url="https://example.com/video",
        title="Delete me",
        output_dir=str(tmp_path),
        filename="delete-me",
        status="failed",
    )
    result = tmp_path / "delete-me.mp4"
    result.write_bytes(b"video")
    task.result_path = str(result)
    queue.tasks[task.task_id] = task
    database.add_record(task.as_dict())

    queue.remove(task.task_id)

    assert task.task_id not in queue.tasks
    assert not result.exists()
    assert database.search() == []
    database.close()


def test_parser_normalizes_formats() -> None:
    info = VideoParser._normalize(
        {
            "id": "abc",
            "title": "Demo",
            "extractor_key": "Youtube",
            "formats": [
                {"format_id": "1", "height": 720, "fps": 30, "ext": "mp4", "filesize": 100},
                {"format_id": "2", "height": 1080, "fps": 30, "ext": "mp4", "filesize": 200},
            ],
        },
        "https://example.com/video",
    )
    assert info["best_height"] == 1080
    assert info["estimated_size"] == 200
    assert info["site"] == "Youtube"


@pytest.mark.parametrize(
    ("text", "expected"),
    [
        (
            "推荐这个视频：\nhttps://youtu.be/abc123?si=test。复制后打开",
            "https://youtu.be/abc123?si=test",
        ),
        (
            "[视频标题](https://www.youtube.com/watch?v=abc123&list=PL1)",
            "https://www.youtube.com/watch?v=abc123&list=PL1",
        ),
        (
            "复制打开抖音 https://v.douyin.com/Ab_C-12/ 观看视频",
            "https://v.douyin.com/Ab_C-12/",
        ),
        (
            "无协议链接 youtu.be/abc123?si=share",
            "https://youtu.be/abc123?si=share",
        ),
        (
            "https%3A%2F%2Fyoutu.be%2Fabc123%3Fsi%3Dencoded",
            "https://youtu.be/abc123?si=encoded",
        ),
        (
            "帮助页 https://example.com/help 视频 https://youtu.be/abc123",
            "https://youtu.be/abc123",
        ),
    ],
)
def test_extract_media_url_from_complex_text(text: str, expected: str) -> None:
    assert extract_media_url(text) == expected


def test_extract_media_url_rejects_non_url_text() -> None:
    assert extract_media_url("这段文字里没有链接") == ""


def test_task_detail_text_matches_status() -> None:
    base = {"downloaded_bytes": 512, "total_bytes": 1024, "progress": 50}
    assert task_detail_text({**base, "status": "queued"}) == "等待空闲下载槽位"
    assert "正在准备" in task_detail_text({**base, "status": "starting"})
    assert "正在合并" in task_detail_text({**base, "status": "processing"})
    assert "下载完成" in task_detail_text({**base, "status": "completed"})
    assert "已暂停" in task_detail_text({**base, "status": "paused"})
    assert task_detail_text({**base, "status": "failed", "error": "测试错误"}) == "测试错误"


def test_system_proxy_fallback_matches_ytdlp_source(monkeypatch) -> None:
    from PySide6.QtNetwork import QNetworkProxy
    from ui.download_page import DownloadPage

    monkeypatch.setattr(
        "urllib.request.getproxies",
        lambda: {"https": "http://127.0.0.1:10808", "http": "http://127.0.0.1:10808"},
    )
    proxy = DownloadPage._system_proxy()
    assert proxy is not None
    assert proxy.hostName() == "127.0.0.1"
    assert proxy.port() == 10808
    assert proxy.type() == QNetworkProxy.ProxyType.HttpProxy

    monkeypatch.setattr(
        "urllib.request.getproxies", lambda: {"https": "socks5://127.0.0.1:1080"}
    )
    assert DownloadPage._system_proxy().type() == QNetworkProxy.ProxyType.Socks5Proxy

    monkeypatch.setattr("urllib.request.getproxies", lambda: {})
    assert DownloadPage._system_proxy() is None


def test_download_progress_is_monotonic_across_video_and_audio(tmp_path: Path) -> None:
    task = DownloadTask(
        url="https://example.com/video",
        title="Demo",
        output_dir=str(tmp_path),
        filename="demo",
    )
    worker = DownloadWorker(task, {})
    updates: list[dict] = []
    worker.progress.connect(lambda _task_id, values: updates.append(values))

    events = [
        {
            "status": "downloading",
            "downloaded_bytes": 50,
            "total_bytes": 100,
            "info_dict": {"format_id": "video", "vcodec": "h264", "acodec": "none"},
        },
        {
            "status": "finished",
            "downloaded_bytes": 100,
            "total_bytes": 100,
            "info_dict": {"format_id": "video", "vcodec": "h264", "acodec": "none"},
        },
        {
            "status": "downloading",
            "downloaded_bytes": 10,
            "total_bytes": 100,
            "info_dict": {"format_id": "audio", "vcodec": "none", "acodec": "aac"},
        },
        {
            "status": "finished",
            "downloaded_bytes": 100,
            "total_bytes": 100,
            "info_dict": {"format_id": "audio", "vcodec": "none", "acodec": "aac"},
        },
    ]
    for event in events:
        worker._last_progress_emit = 0
        worker._progress_hook(event)

    percentages = [item["progress"] for item in updates]
    assert percentages == sorted(percentages)
    assert percentages[1] == 50.0
    assert percentages[-1] == 99.5
    assert updates[2]["downloaded_bytes"] == 110
    assert updates[2]["total_bytes"] == 200

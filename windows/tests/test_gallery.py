from __future__ import annotations

import json
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest
from PySide6.QtCore import QCoreApplication, QEventLoop, QObject, QTimer, Signal, Slot

from core.formatter import cleanup_task_artifacts
from core.gallery import (
    GalleryDownloadWorker,
    GalleryError,
    _image_suffix,
    classify_douyin_url,
    extract_gallery_assets,
    parse_douyin_gallery,
    parse_gallery_detail,
)
from core.models import DownloadTask
from core.parser import VideoParser
from core.queue_manager import PERSISTENT_TASK_FIELDS, QueueManager
from database.database import HistoryDatabase
from ui.components import task_detail_text


def make_detail(count: int = 3) -> dict:
    return {
        "aweme_id": "7123456789012345678",
        "desc": "三亚旅行攻略 #旅行",
        "author": {"nickname": "旅行者小苏"},
        "create_time": 1710043200,
        "images": [
            {"url_list": [f"https://p3.douyinpic.com/image{i}.jpeg?x-expires=1"]}
            for i in range(count)
        ],
    }


@pytest.mark.parametrize(
    ("url", "expected"),
    [
        ("https://www.douyin.com/note/7123456789012345678", ("7123456789012345678", "note")),
        ("https://www.douyin.com/slides/7123456789012345678/", ("7123456789012345678", "note")),
        ("https://www.douyin.com/video/6961737553342991651", ("6961737553342991651", "video")),
        ("https://www.douyin.com/?modal_id=7123456789", ("7123456789", "video")),
        ("https://v.douyin.com/Ab_C-12/", ("", "short")),
        (
            "https://www.iesdouyin.com/share/note/7123456789012345678/",
            ("7123456789012345678", "note"),
        ),
        (
            "https://www.iesdouyin.com/share/video/7123456789012345678/",
            ("7123456789012345678", "video"),
        ),
        ("https://www.douyin.com/user/MS4wLjAB", None),
        ("https://www.youtube.com/watch?v=abc", None),
    ],
)
def test_classify_douyin_url(url: str, expected) -> None:
    target = classify_douyin_url(url)
    if expected is None:
        assert target is None
    else:
        assert (target.aweme_id, target.kind) == expected


def test_parse_gallery_detail_normalization() -> None:
    info = parse_gallery_detail(make_detail(3), "https://v.douyin.com/AbC12/")
    assert info["is_gallery"] is True
    assert info["image_count"] == 3
    assert info["title"] == "三亚旅行攻略 #旅行"
    assert info["uploader"] == "旅行者小苏"
    assert info["site"] == "Douyin"
    assert info["webpage_url"] == "https://www.douyin.com/note/7123456789012345678"
    assert info["formats"] == []
    assert info["duration"] is None
    assert info["upload_date"] == "20240310"
    assert info["thumbnail"].startswith("https://")


def test_extract_gallery_assets_includes_live_photo_video() -> None:
    detail = make_detail(1)
    detail["images"][0]["video"] = {
        "play_addr": {"url_list": ["https://v3.douyinvod.com/live-photo.mp4"]}
    }
    assets = extract_gallery_assets(detail)
    assert assets[0].image_candidates[0].startswith("https://p3.douyinpic.com/")
    assert assets[0].motion_candidates == ["https://v3.douyinvod.com/live-photo.mp4"]
    assert assets[0].is_gif is False
    info = parse_gallery_detail(detail, "https://www.douyin.com/note/1")
    assert info["motion_count"] == 1


def test_parse_gallery_detail_identifies_gif_metadata() -> None:
    detail = make_detail(1)
    detail["images"][0]["format"] = "gif"
    info = parse_gallery_detail(detail, "https://www.douyin.com/note/1")
    assert info["gif_count"] == 1
    assert info["motion_count"] == 0


def test_parse_gallery_detail_rejects_non_gallery() -> None:
    detail = make_detail()
    detail["images"] = []
    with pytest.raises(GalleryError):
        parse_gallery_detail(detail, "https://www.douyin.com/note/1")


def test_image_suffix_detection() -> None:
    assert _image_suffix("https://x/y~noop.webp?a=1") == ".webp"
    assert _image_suffix("https://x/img.HEIC?a=1") == ".heic"
    assert _image_suffix("https://x/img.jpeg?a=1") == ".jpg"
    assert _image_suffix("https://x/no-ext", "image/png") == ".png"
    assert _image_suffix("https://x/no-ext") == ".jpg"


def test_fetch_detail_without_payload_mentions_cookies(monkeypatch) -> None:
    from core import gallery

    monkeypatch.setattr(
        gallery, "_http_get", lambda *args, **kwargs: (b"{}", "url", {})
    )
    with pytest.raises(GalleryError) as excinfo:
        gallery.fetch_aweme_detail("7123", {})
    assert "Cookie" in str(excinfo.value)


def test_fetch_detail_request_identifies_webapp(monkeypatch) -> None:
    """Without aid=6383 douyin filters image galleries out of the response."""
    from core import gallery

    detail_json = json.dumps({"aweme_detail": make_detail(1)}).encode("utf-8")
    requested: list[str] = []

    def fake_http_get(request, config, timeout, cookiejar=None):
        requested.append(request.full_url)
        return detail_json, request.full_url, {}

    monkeypatch.setattr(gallery, "_http_get", fake_http_get)
    gallery.fetch_aweme_detail("7123", {})
    assert "aid=6383" in requested[0]
    assert "device_platform=webapp" in requested[0]


def test_parse_gallery_through_short_link(monkeypatch) -> None:
    from core import gallery

    detail_json = json.dumps({"aweme_detail": make_detail(2)}).encode("utf-8")

    def fake_http_get(request, config, timeout, cookiejar=None):
        if "v.douyin.com" in request.full_url:
            return b"", "https://www.douyin.com/note/7123456789012345678?previous_page=app", {}
        return detail_json, request.full_url, {}

    monkeypatch.setattr(gallery, "_http_get", fake_http_get)
    info = parse_douyin_gallery("https://v.douyin.com/AbC12/", {})
    assert info["is_gallery"] is True
    assert info["image_count"] == 2


def test_parser_routes_note_url_without_ytdlp(monkeypatch) -> None:
    from core import gallery

    monkeypatch.setattr(gallery, "fetch_aweme_detail", lambda aweme_id, config: make_detail(4))
    info = VideoParser({}).parse("https://www.douyin.com/note/7123456789012345678")
    assert info["is_gallery"] is True
    assert info["image_count"] == 4
    assert info["site"] == "Douyin"


def test_parser_falls_back_to_gallery_for_video_url(monkeypatch) -> None:
    from core import gallery
    from core.douyin_resolver import ResolverError

    class BrokenResolver:
        def __init__(self, _config: dict) -> None:
            pass

        def resolve(self, _url: str):
            raise ResolverError("web player unavailable")

    class BrokenYoutubeDL:
        def __init__(self, options: dict) -> None:
            pass

        def __enter__(self):
            return self

        def __exit__(self, *_args) -> None:
            return None

        def extract_info(self, _url: str, download: bool) -> dict:
            raise RuntimeError("no video formats found")

    monkeypatch.setitem(sys.modules, "yt_dlp", SimpleNamespace(YoutubeDL=BrokenYoutubeDL))
    monkeypatch.setattr("core.parser.DouyinResolver", BrokenResolver)
    monkeypatch.setattr(gallery, "fetch_aweme_detail", lambda aweme_id, config: make_detail(5))
    info = VideoParser({}).parse("https://www.douyin.com/video/7123456789012345678")
    assert info["is_gallery"] is True
    assert info["image_count"] == 5


class WorkingYoutubeDL:
    def __init__(self, options: dict) -> None:
        pass

    def __enter__(self):
        return self

    def __exit__(self, *_args) -> None:
        return None

    def extract_info(self, url: str, download: bool) -> dict:
        return {"id": "vid", "title": "抖音视频", "webpage_url": url, "formats": [{"height": 720}]}


def test_parser_keeps_short_link_url_for_ytdlp(monkeypatch) -> None:
    """Video share links must reach yt-dlp unchanged (cookieless generic path)."""
    from core import gallery
    from core.douyin_resolver import ResolverError

    seen: list[str] = []

    class RecordingYoutubeDL(WorkingYoutubeDL):
        def extract_info(self, url: str, download: bool) -> dict:
            seen.append(url)
            return super().extract_info(url, download)

    class BrokenResolver:
        def __init__(self, _config: dict) -> None:
            pass

        def resolve(self, _url: str):
            raise ResolverError("web player unavailable")

    def fake_http_get(request, config, timeout, cookiejar=None):
        return b"", "https://www.iesdouyin.com/share/video/7123456789012345678/", {}

    monkeypatch.setitem(sys.modules, "yt_dlp", SimpleNamespace(YoutubeDL=RecordingYoutubeDL))
    monkeypatch.setattr(gallery, "_http_get", fake_http_get)
    monkeypatch.setattr("core.parser.DouyinResolver", BrokenResolver)
    info = VideoParser({}).parse("看这个 https://v.douyin.com/AbC12/ 好看")
    assert seen == ["https://v.douyin.com/AbC12/"]
    assert info["title"] == "抖音视频"


def test_parser_short_link_resolution_failure_still_uses_ytdlp(monkeypatch) -> None:
    from core import gallery

    def failing_http_get(request, config, timeout, cookiejar=None):
        raise OSError("network down")

    monkeypatch.setitem(sys.modules, "yt_dlp", SimpleNamespace(YoutubeDL=WorkingYoutubeDL))
    monkeypatch.setattr(gallery, "_http_get", failing_http_get)
    info = VideoParser({}).parse("https://v.douyin.com/AbC12/")
    assert info["title"] == "抖音视频"


class RecordingWorker(GalleryDownloadWorker):
    """Collects signal emissions so assertions can run without an event loop."""

    def __init__(self, task: DownloadTask, config: dict) -> None:
        super().__init__(task, config)
        self.events: list[tuple] = []
        self.progress.connect(lambda _tid, values: self.events.append(("progress", values)))
        self.finished.connect(lambda _tid, result: self.events.append(("finished", result)))
        self.failed.connect(lambda _tid, error: self.events.append(("failed", error)))
        self.cancelled.connect(lambda _tid: self.events.append(("cancelled",)))


def make_gallery_task(tmp_path: Path, **overrides) -> DownloadTask:
    defaults = dict(
        url="https://www.douyin.com/note/7123456789012345678",
        title="三亚旅行攻略",
        output_dir=str(tmp_path),
        filename="trip",
        download_type="gallery",
        file_format="jpg",
    )
    defaults.update(overrides)
    return DownloadTask(**defaults)


@pytest.fixture()
def patched_gallery_http(monkeypatch):
    from core import gallery

    calls: list[str] = []
    monkeypatch.setattr(gallery, "fetch_aweme_detail", lambda aweme_id, config: make_detail(3))

    def fake_http_get(request, config, timeout, cookiejar=None):
        calls.append(request.full_url)
        return b"jpeg-bytes", request.full_url, {"Content-Type": "image/jpeg"}

    monkeypatch.setattr(gallery, "_http_get", fake_http_get)
    return calls


def test_worker_downloads_all_images(tmp_path: Path, patched_gallery_http) -> None:
    worker = RecordingWorker(make_gallery_task(tmp_path), {})
    worker.run()
    folder = tmp_path / "trip"
    assert sorted(path.name for path in folder.iterdir()) == ["01.jpg", "02.jpg", "03.jpg"]
    finished = [event for event in worker.events if event[0] == "finished"]
    assert len(finished) == 1
    assert finished[0][1]["result_path"] == str(folder)
    assert finished[0][1]["image_count"] == 3
    assert finished[0][1]["total_bytes"] == 30
    percentages = [values["progress"] for kind, values in worker.events if kind == "progress"]
    assert percentages == sorted(percentages)
    assert percentages[-1] == pytest.approx(99.5)


def test_worker_downloads_live_photo_and_direct_gif(tmp_path: Path, monkeypatch) -> None:
    from core import gallery

    detail = make_detail(2)
    detail["images"][0]["video"] = {
        "play_addr": {"url_list": ["https://v3.douyinvod.com/live-photo"]}
    }
    detail["images"][1]["url_list"] = ["https://p3.douyinpic.com/animated"]
    monkeypatch.setattr(gallery, "fetch_aweme_detail", lambda aweme_id, config: detail)

    def fake_http_get(request, config, timeout, cookiejar=None):
        url = request.full_url
        if "douyinvod" in url:
            return b"mp4-bytes", url, {"Content-Type": "video/mp4"}
        if "animated" in url:
            return b"gif-bytes", url, {"Content-Type": "image/gif"}
        return b"jpeg-bytes", url, {"Content-Type": "image/jpeg"}

    monkeypatch.setattr(gallery, "_http_get", fake_http_get)
    worker = RecordingWorker(make_gallery_task(tmp_path), {})
    worker.run()
    folder = tmp_path / "trip"
    assert sorted(path.name for path in folder.iterdir()) == [
        "01.jpg",
        "01_live.mp4",
        "02.gif",
    ]
    finished = [event for event in worker.events if event[0] == "finished"]
    assert finished[0][1]["image_count"] == 2
    assert finished[0][1]["media_count"] == 3


def test_worker_falls_back_to_next_cdn_url(tmp_path: Path, monkeypatch) -> None:
    from core import gallery

    detail = make_detail(1)
    detail["images"][0]["url_list"] = [
        "https://cdn-a.douyinpic.com/image0.jpeg",
        "https://cdn-b.douyinpic.com/image0.jpeg",
    ]
    monkeypatch.setattr(gallery, "fetch_aweme_detail", lambda aweme_id, config: detail)

    def fake_http_get(request, config, timeout, cookiejar=None):
        if "cdn-a" in request.full_url:
            raise OSError("connection reset")
        return b"ok", request.full_url, {"Content-Type": "image/jpeg"}

    monkeypatch.setattr(gallery, "_http_get", fake_http_get)
    worker = RecordingWorker(make_gallery_task(tmp_path), {})
    worker.run()
    assert (tmp_path / "trip" / "01.jpg").read_bytes() == b"ok"
    assert not [event for event in worker.events if event[0] == "failed"]


def test_worker_cancel_between_images(tmp_path: Path, monkeypatch) -> None:
    from core import gallery

    fetched: list[int] = []

    def counting_http_get(request, config, timeout, cookiejar=None):
        fetched.append(1)
        if len(fetched) == 2:
            worker.cancel()
        return b"jpeg-bytes", request.full_url, {"Content-Type": "image/jpeg"}

    monkeypatch.setattr(gallery, "fetch_aweme_detail", lambda aweme_id, config: make_detail(3))
    monkeypatch.setattr(gallery, "_http_get", counting_http_get)
    worker = RecordingWorker(make_gallery_task(tmp_path), {})
    worker.run()
    assert ("cancelled",) in worker.events
    assert not [event for event in worker.events if event[0] == "finished"]
    names = sorted(path.name for path in (tmp_path / "trip").iterdir())
    assert "03.jpg" not in names


def test_worker_skip_conflict_keeps_existing_file(tmp_path: Path, patched_gallery_http) -> None:
    folder = tmp_path / "trip"
    folder.mkdir()
    existing = folder / "01.jpg"
    existing.write_bytes(b"old-image")
    task = make_gallery_task(tmp_path, conflict_action="skip")
    RecordingWorker(task, {}).run()
    assert existing.read_bytes() == b"old-image"


def test_worker_overwrite_clears_stale_numbered_files(tmp_path: Path, patched_gallery_http) -> None:
    folder = tmp_path / "trip"
    folder.mkdir()
    stale = folder / "99.jpg"
    stale.write_bytes(b"stale")
    notes = folder / "readme.txt"
    notes.write_bytes(b"keep me")
    task = make_gallery_task(tmp_path, conflict_action="overwrite")
    RecordingWorker(task, {}).run()
    assert not stale.exists()
    assert notes.exists()
    assert (folder / "01.jpg").read_bytes() == b"jpeg-bytes"


def test_worker_overwrite_clears_stale_live_photo_file(
    tmp_path: Path, patched_gallery_http
) -> None:
    folder = tmp_path / "trip"
    folder.mkdir()
    stale = folder / "01_live.mp4"
    stale.write_bytes(b"stale-live-photo")
    task = make_gallery_task(tmp_path, conflict_action="overwrite")
    RecordingWorker(task, {}).run()
    assert not stale.exists()


def test_worker_fails_for_non_gallery_link(tmp_path: Path, monkeypatch) -> None:
    from core import gallery

    detail = make_detail()
    detail["images"] = []
    monkeypatch.setattr(gallery, "fetch_aweme_detail", lambda aweme_id, config: detail)
    worker = RecordingWorker(make_gallery_task(tmp_path), {})
    worker.run()
    failed = [event for event in worker.events if event[0] == "failed"]
    assert len(failed) == 1
    assert "图集" in failed[0][1]


class FakeGalleryWorker(QObject):
    progress = Signal(str, dict)
    status_changed = Signal(str, str)
    finished = Signal(str, dict)
    failed = Signal(str, str)
    cancelled = Signal(str)

    def __init__(self, task: DownloadTask, config: dict) -> None:
        super().__init__()
        self.task = task

    def pause(self) -> None:
        pass

    def resume(self) -> None:
        pass

    def cancel(self) -> None:
        pass

    @Slot()
    def run(self) -> None:
        folder = Path(self.task.output_dir) / self.task.filename
        folder.mkdir(parents=True, exist_ok=True)
        (folder / "01.jpg").write_bytes(b"image")
        self.finished.emit(
            self.task.task_id,
            {"result_path": str(folder), "total_bytes": 5, "image_count": 1},
        )


def test_queue_dispatches_gallery_worker(monkeypatch, tmp_path: Path) -> None:
    QCoreApplication.instance() or QCoreApplication([])
    monkeypatch.setattr("core.queue_manager.GalleryDownloadWorker", FakeGalleryWorker)
    database = HistoryDatabase(Path(":memory:"))
    queue = QueueManager(lambda: {}, database, max_concurrent=1)
    loop = QEventLoop()
    queue.queue_idle.connect(loop.quit)
    task = make_gallery_task(tmp_path)
    queue.add_task(task)
    QTimer.singleShot(3000, loop.quit)
    loop.exec()
    QCoreApplication.processEvents()
    queue.shutdown()

    assert task.status == "completed"
    assert task.image_count == 1
    assert task.result_path == str(tmp_path / "trip")
    rows = database.search()
    assert rows[0]["save_path"] == str(tmp_path / "trip")
    options = json.loads(rows[0]["options_json"])
    assert options["download_type"] == "gallery"
    assert options["image_count"] == 1
    database.close()


def test_ensure_unique_filename_renames_gallery_folder(tmp_path: Path) -> None:
    database = HistoryDatabase(Path(":memory:"))
    queue = QueueManager(lambda: {}, database, max_concurrent=2)
    (tmp_path / "trip").mkdir()
    first = make_gallery_task(tmp_path, filename="trip", status="downloading")
    second = make_gallery_task(tmp_path, filename="trip")
    queue.tasks[first.task_id] = first
    queue.tasks[second.task_id] = second
    queue._ensure_unique_filename(second)
    assert second.filename == "trip(1)"
    database.close()


def test_cleanup_removes_gallery_folder_only(tmp_path: Path) -> None:
    folder = tmp_path / "trip"
    folder.mkdir()
    (folder / "01.jpg").write_bytes(b"image")
    unrelated = tmp_path / "other.mp4"
    unrelated.write_bytes(b"video")
    task = make_gallery_task(tmp_path, filename="trip", result_path=str(folder))
    assert cleanup_task_artifacts(task) == []
    assert not folder.exists()
    assert unrelated.exists()


def test_persistent_fields_include_gallery_state() -> None:
    assert "image_count" in PERSISTENT_TASK_FIELDS
    assert "download_type" in PERSISTENT_TASK_FIELDS


def test_task_detail_text_gallery_variants() -> None:
    completed = {
        "status": "completed",
        "download_type": "gallery",
        "image_count": 3,
        "total_bytes": 2048,
    }
    assert "3 张图片" in task_detail_text(completed)
    downloading = {
        "status": "downloading",
        "download_type": "gallery",
        "image_count": 4,
        "progress": 50.0,
        "speed": 100,
    }
    assert "2 / 4 张" in task_detail_text(downloading)

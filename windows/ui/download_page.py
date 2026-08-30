from __future__ import annotations

import logging
import os
import re
import threading
import urllib.request
from collections import OrderedDict
from pathlib import Path
from typing import Any
from urllib.parse import unquote, urlsplit

from PySide6.QtCore import QObject, QThread, Qt, QUrl, Signal, Slot
from PySide6.QtGui import QDesktopServices, QPixmap
from PySide6.QtNetwork import (
    QNetworkAccessManager,
    QNetworkProxy,
    QNetworkReply,
    QNetworkRequest,
)
from PySide6.QtWidgets import (
    QApplication,
    QCheckBox,
    QComboBox,
    QFileDialog,
    QGridLayout,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QMessageBox,
    QPushButton,
    QScrollArea,
    QVBoxLayout,
    QWidget,
)

from config.settings import ConfigManager
from core.formatter import (
    human_bytes,
    human_duration,
    safe_filename,
    site_directory,
    unique_directory_name,
    unique_filename,
)
from core.models import DownloadTask, RUNNING_STATUSES
from core.parser import ParseCancelled, VideoParser, extract_media_url
from core.queue_manager import QueueManager
from ui.components import GlassCard, GlassComboBox, TaskCard


logger = logging.getLogger("su_downloader")

LANGUAGE_CODE = re.compile(r"(?i)^(?:all(?:-[\w]+)?|[a-z]{2,3}(?:[-_][a-z0-9]{2,8})?(?:\.\*)?)$")


class ParseWorker(QObject):
    finished = Signal(dict)
    failed = Signal(str)
    cancelled = Signal()

    def __init__(self, url: str, config: dict[str, Any]) -> None:
        super().__init__()
        self.url = url
        self.config = config
        self._cancelled = threading.Event()

    def cancel(self) -> None:
        self._cancelled.set()

    def is_cancelled(self) -> bool:
        return self._cancelled.is_set()

    @Slot()
    def run(self) -> None:
        try:
            info = VideoParser(self.config, cancel_event=self._cancelled).parse(self.url)
            if self._cancelled.is_set():
                raise ParseCancelled("解析已取消")
            logger.info("解析成功：%s (%s)", info.get("title"), info.get("site"))
            self.finished.emit(info)
        except ParseCancelled:
            logger.info("解析已取消：%s", self.url)
            self.cancelled.emit()
        except Exception as exc:
            logger.warning("解析失败：%s", self.url, exc_info=True)
            self.failed.emit(str(exc).strip() or exc.__class__.__name__)


class DownloadPage(QWidget):
    def __init__(
        self, queue_manager: QueueManager, config: ConfigManager, parent: QWidget | None = None
    ) -> None:
        super().__init__(parent)
        self.queue = queue_manager
        self.config = config
        self.video_info: dict[str, Any] | None = None
        self.task_cards: dict[str, TaskCard] = {}
        self._parse_thread: QThread | None = None
        self._parse_worker: ParseWorker | None = None
        self.network = QNetworkAccessManager(self)
        self._thumbnail_cache: OrderedDict[str, QPixmap] = OrderedDict()
        self._parsed_url: str = ""
        self._gallery_mode = False
        self._build_ui()
        self._load_defaults()
        self._apply_network_proxy()
        self.queue.task_added.connect(self._task_added)
        self.queue.task_updated.connect(self._task_updated)
        self.queue.task_removed.connect(self._task_removed)
        self.queue.cleanup_failed.connect(self._cleanup_failed)

    def _build_ui(self) -> None:
        outer = QVBoxLayout(self)
        outer.setContentsMargins(28, 24, 28, 24)
        outer.setSpacing(17)

        title = QLabel("下载中心")
        title.setObjectName("PageTitle")
        outer.addWidget(title)
        subtitle = QLabel("粘贴视频链接，解析后选择画质、格式和保存位置")
        subtitle.setObjectName("PageSubtitle")
        outer.addWidget(subtitle)

        content_scroll = QScrollArea()
        content_scroll.setWidgetResizable(True)
        content_scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        content = QWidget()
        content_layout = QVBoxLayout(content)
        content_layout.setContentsMargins(0, 3, 6, 10)
        content_layout.setSpacing(16)

        input_card = GlassCard()
        input_layout = QHBoxLayout(input_card)
        input_layout.setContentsMargins(18, 17, 18, 17)
        self.url_input = QLineEdit()
        self.url_input.setPlaceholderText("粘贴 YouTube、Bilibili、Twitter 或其他 yt-dlp 支持的链接…")
        self.url_input.setClearButtonEnabled(True)
        self.url_input.textChanged.connect(self._url_text_changed)
        self.url_input.returnPressed.connect(self.parse_url)
        input_layout.addWidget(self.url_input, 1)
        self.paste_button = QPushButton("粘贴")
        self.paste_button.setObjectName("PasteButton")
        self.paste_button.setToolTip("从剪贴板粘贴链接或分享文本")
        self.paste_button.clicked.connect(self._paste_url)
        input_layout.addWidget(self.paste_button)
        self.parse_button = QPushButton("解析链接")
        self.parse_button.setObjectName("PrimaryButton")
        self.parse_button.clicked.connect(self.parse_url)
        input_layout.addWidget(self.parse_button)
        content_layout.addWidget(input_card)

        self.info_card = GlassCard()
        info_layout = QHBoxLayout(self.info_card)
        info_layout.setContentsMargins(18, 18, 18, 18)
        info_layout.setSpacing(18)
        self.thumbnail_label = QLabel("等待解析")
        self.thumbnail_label.setObjectName("ThumbnailPlaceholder")
        self.thumbnail_label.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.thumbnail_label.setFixedSize(248, 140)
        info_layout.addWidget(self.thumbnail_label)
        info_text = QVBoxLayout()
        self.video_title = QLabel("尚未解析视频")
        self.video_title.setObjectName("InfoTitle")
        self.video_title.setWordWrap(True)
        info_text.addWidget(self.video_title)
        self.video_meta = QLabel("作者 --    时长 --:--    画质 --    大小 --")
        self.video_meta.setObjectName("Muted")
        self.video_meta.setWordWrap(True)
        info_text.addWidget(self.video_meta)
        self.video_description = QLabel("解析后将在这里显示视频信息。")
        self.video_description.setObjectName("PageSubtitle")
        self.video_description.setWordWrap(True)
        self.video_description.setMaximumHeight(58)
        info_text.addWidget(self.video_description)
        info_text.addStretch()
        info_layout.addLayout(info_text, 1)
        content_layout.addWidget(self.info_card)

        settings_card = GlassCard()
        settings_layout = QVBoxLayout(settings_card)
        settings_layout.setContentsMargins(18, 17, 18, 18)
        settings_layout.setSpacing(13)
        section_title = QLabel("下载设置")
        section_title.setObjectName("SectionTitle")
        settings_layout.addWidget(section_title)

        grid = QGridLayout()
        grid.setHorizontalSpacing(14)
        grid.setVerticalSpacing(11)
        grid.setColumnStretch(1, 1)
        grid.setColumnStretch(3, 1)
        grid.addWidget(QLabel("下载类型"), 0, 0)
        self.type_combo = GlassComboBox()
        self.type_combo.addItem("视频", "video")
        self.type_combo.addItem("视频 + 字幕", "video_subs")
        self.type_combo.addItem("仅音频", "audio")
        self.type_combo.addItem("MP3", "mp3")
        self.type_combo.currentIndexChanged.connect(self._update_format_choices)
        grid.addWidget(self.type_combo, 0, 1)
        grid.addWidget(QLabel("视频质量"), 0, 2)
        self.quality_combo = GlassComboBox()
        for label, value in (
            ("自动最佳", "best"),
            ("4K · 2160p", "2160"),
            ("2K · 1440p", "1440"),
            ("Full HD · 1080p", "1080"),
            ("HD · 720p", "720"),
            ("SD · 540p", "540"),
            ("SD · 480p", "480"),
        ):
            self.quality_combo.addItem(label, value)
        grid.addWidget(self.quality_combo, 0, 3)

        grid.addWidget(QLabel("文件格式"), 1, 0)
        self.format_combo = GlassComboBox()
        grid.addWidget(self.format_combo, 1, 1)
        grid.addWidget(QLabel("字幕语言"), 1, 2)
        self.language_input = QLineEdit()
        self.language_input.setPlaceholderText("zh-Hans,en")
        self.language_input.setToolTip("使用逗号分隔 yt-dlp 语言代码")
        grid.addWidget(self.language_input, 1, 3)

        grid.addWidget(QLabel("文件名"), 2, 0)
        self.filename_input = QLineEdit()
        self.filename_input.setPlaceholderText("支持 %(title)s、%(uploader)s、%(upload_date)s、%(id)s")
        grid.addWidget(self.filename_input, 2, 1, 1, 3)

        grid.addWidget(QLabel("保存位置"), 3, 0)
        path_row = QHBoxLayout()
        self.path_input = QLineEdit()
        path_row.addWidget(self.path_input, 1)
        browse_button = QPushButton("修改")
        browse_button.clicked.connect(self._browse_directory)
        path_row.addWidget(browse_button)
        grid.addLayout(path_row, 3, 1, 1, 3)
        settings_layout.addLayout(grid)

        options_row = QHBoxLayout()
        self.download_subtitle = QCheckBox("下载字幕")
        options_row.addWidget(self.download_subtitle)
        self.embed_subtitle = QCheckBox("嵌入字幕")
        options_row.addWidget(self.embed_subtitle)
        options_row.addStretch()
        self.start_button = QPushButton("开始下载")
        self.start_button.setObjectName("PrimaryButton")
        self.start_button.setMinimumWidth(145)
        self.start_button.clicked.connect(self.start_download)
        options_row.addWidget(self.start_button)
        settings_layout.addLayout(options_row)
        content_layout.addWidget(settings_card)

        tasks_header = QHBoxLayout()
        tasks_title = QLabel("当前任务")
        tasks_title.setObjectName("SectionTitle")
        tasks_header.addWidget(tasks_title)
        tasks_header.addStretch()
        self.clear_finished_button = QPushButton("清空已结束")
        self.clear_finished_button.setToolTip("从列表移除已结束的任务，文件与历史记录会保留")
        self.clear_finished_button.clicked.connect(self._clear_finished_tasks)
        self.clear_finished_button.setVisible(False)
        tasks_header.addWidget(self.clear_finished_button)
        self.task_count_label = QLabel("0 个任务")
        self.task_count_label.setObjectName("Muted")
        tasks_header.addWidget(self.task_count_label)
        content_layout.addLayout(tasks_header)

        self.tasks_widget = QWidget()
        self.tasks_layout = QVBoxLayout(self.tasks_widget)
        self.tasks_layout.setContentsMargins(0, 0, 0, 0)
        self.tasks_layout.setSpacing(11)
        self.empty_tasks = QLabel("下载任务会显示在这里")
        self.empty_tasks.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.empty_tasks.setObjectName("Muted")
        self.empty_tasks.setMinimumHeight(85)
        self.tasks_layout.addWidget(self.empty_tasks)
        content_layout.addWidget(self.tasks_widget)
        content_layout.addStretch()

        content_scroll.setWidget(content)
        outer.addWidget(content_scroll, 1)

    def _load_defaults(self) -> None:
        self._default_path = str(self.config.resolved_download_directory())
        self.path_input.setText(self._default_path)
        self._default_quality = str(self.config.get("download.default_quality", "best"))
        self._select_data(self.quality_combo, self._default_quality)
        self._default_language = str(self.config.get("subtitles.language", "zh-Hans,en"))
        self.language_input.setText(self._default_language)
        self._default_sub_download = bool(self.config.get("subtitles.download", False))
        self.download_subtitle.setChecked(self._default_sub_download)
        self._default_sub_embed = bool(self.config.get("subtitles.embed", False))
        self.embed_subtitle.setChecked(self._default_sub_embed)
        self._default_format = str(self.config.get("download.default_format", "mp4"))
        if self._default_format in {"mp3", "flac"}:
            self._select_data(
                self.type_combo, "mp3" if self._default_format == "mp3" else "audio"
            )
        self._update_format_choices()
        self._select_data(self.format_combo, self._default_format)

    @staticmethod
    def _select_data(combo: QComboBox, value: str) -> None:
        index = combo.findData(value)
        if index >= 0:
            combo.setCurrentIndex(index)

    @staticmethod
    def _default_type_for(file_format: str) -> str:
        if file_format == "mp3":
            return "mp3"
        if file_format == "flac":
            return "audio"
        return "video"

    def refresh_defaults(self) -> None:
        """Advance defaults only for controls the user has not edited away."""
        new_path = str(self.config.resolved_download_directory())
        if self.path_input.text().strip() == self._default_path:
            self.path_input.setText(new_path)
        self._default_path = new_path

        new_quality = str(self.config.get("download.default_quality", "best"))
        if self.quality_combo.currentData() == self._default_quality:
            self._select_data(self.quality_combo, new_quality)
        self._default_quality = new_quality

        new_language = str(self.config.get("subtitles.language", "zh-Hans,en"))
        if self.language_input.text() == self._default_language:
            self.language_input.setText(new_language)
        self._default_language = new_language

        new_sub_download = bool(self.config.get("subtitles.download", False))
        if self.download_subtitle.isChecked() == self._default_sub_download:
            self.download_subtitle.setChecked(new_sub_download)
        self._default_sub_download = new_sub_download

        new_sub_embed = bool(self.config.get("subtitles.embed", False))
        if self.embed_subtitle.isChecked() == self._default_sub_embed:
            self.embed_subtitle.setChecked(new_sub_embed)
        self._default_sub_embed = new_sub_embed

        new_format = str(self.config.get("download.default_format", "mp4"))
        if (
            self._default_type_for(self._default_format) == self.type_combo.currentData()
            and self.format_combo.currentData() == self._default_format
        ):
            if new_format in {"mp3", "flac"}:
                self._select_data(
                    self.type_combo, "mp3" if new_format == "mp3" else "audio"
                )
            self._update_format_choices()
            self._select_data(self.format_combo, new_format)
        self._default_format = new_format

        self._apply_network_proxy()

    def is_parsing(self) -> bool:
        return self._parse_thread is not None and self._parse_thread.isRunning()

    @Slot(str)
    def _url_text_changed(self, text: str) -> None:
        if text.strip():
            return
        self.cancel_parse(reset_preview=True)

    @Slot()
    def _paste_url(self) -> None:
        text = QApplication.clipboard().text().strip()
        if not text:
            QMessageBox.information(self, "剪贴板为空", "请先复制视频链接或分享文本。")
            return
        self.url_input.setText(text)
        self.url_input.setFocus()
        self.url_input.setCursorPosition(len(text))

    def cancel_parse(self, *, reset_preview: bool = False) -> None:
        """Cancel the active metadata parse without blocking the Qt UI thread."""
        if self._parse_worker is not None:
            self._parse_worker.cancel()
        if reset_preview:
            self._reset_parse_preview()
        if self.is_parsing():
            self.parse_button.setEnabled(False)
            self.parse_button.setText("取消中…")

    def _reset_parse_preview(self) -> None:
        self.video_info = None
        self._parsed_url = ""
        if self._gallery_mode:
            self._restore_video_options()
        self._set_thumbnail_placeholder("等待解析")
        self.video_title.setText("尚未解析视频")
        self.video_meta.setText("作者 --    时长 --:--    画质 --    大小 --")
        self.video_meta.setToolTip("")
        self.video_description.setText("解析后将在这里显示视频信息。")
        self.filename_input.clear()

    def _apply_network_proxy(self) -> None:
        """Route Qt-level requests (thumbnail fetches) like yt-dlp: config > env > system."""
        network = self.config.get("network", {}) or {}
        url = str(network.get("proxy_url") or "").strip()
        if network.get("proxy_enabled") and url:
            config_type = str(network.get("proxy_type") or "http").lower()
            parsed = urlsplit(url if "://" in url else f"{config_type}://{url}")
            scheme = (parsed.scheme or config_type).lower()
            proxy_type = (
                QNetworkProxy.ProxyType.Socks5Proxy
                if scheme.startswith("socks")
                else QNetworkProxy.ProxyType.HttpProxy
            )
            proxy = QNetworkProxy(
                proxy_type,
                parsed.hostname or "",
                parsed.port or 0,
                parsed.username or "",
                parsed.password or "",
            )
        else:
            proxy = (
                self._env_proxy()
                or self._system_proxy()
                or QNetworkProxy(QNetworkProxy.ProxyType.DefaultProxy)
            )
        self.network.setProxy(proxy)

    @staticmethod
    def _env_proxy() -> QNetworkProxy | None:
        value = (
            os.environ.get("HTTPS_PROXY")
            or os.environ.get("https_proxy")
            or os.environ.get("HTTP_PROXY")
            or os.environ.get("http_proxy")
        )
        if not value:
            return None
        parsed = urlsplit(value if "://" in value else f"http://{value}")
        if not parsed.hostname:
            return None
        proxy_type = (
            QNetworkProxy.ProxyType.Socks5Proxy
            if (parsed.scheme or "").lower().startswith("socks")
            else QNetworkProxy.ProxyType.HttpProxy
        )
        return QNetworkProxy(
            proxy_type,
            parsed.hostname,
            parsed.port or 0,
            parsed.username or "",
            parsed.password or "",
        )

    @staticmethod
    def _system_proxy() -> QNetworkProxy | None:
        """Read the OS proxy (Windows registry) the same way yt-dlp's Python stack does.

        urllib.getproxies() reports env vars first and the Windows registry
        proxy second, so this stays consistent with what yt-dlp actually uses.
        """
        proxies = urllib.request.getproxies()
        value = proxies.get("https") or proxies.get("http")
        if not value:
            return None
        parsed = urlsplit(value if "://" in value else f"http://{value}")
        if not parsed.hostname:
            return None
        proxy_type = (
            QNetworkProxy.ProxyType.Socks5Proxy
            if (parsed.scheme or "").lower().startswith("socks")
            else QNetworkProxy.ProxyType.HttpProxy
        )
        return QNetworkProxy(
            proxy_type,
            parsed.hostname,
            parsed.port or 0,
            unquote(parsed.username or ""),
            unquote(parsed.password or ""),
        )

    def _update_format_choices(self) -> None:
        previous = self.format_combo.currentData() if self.format_combo.count() else None
        kind = self.type_combo.currentData()
        self.format_combo.clear()
        choices = (("MP4", "mp4"), ("MKV", "mkv"), ("WEBM", "webm"))
        if kind == "audio":
            choices = (("MP3", "mp3"), ("FLAC", "flac"))
        elif kind == "mp3":
            choices = (("MP3", "mp3"),)
        for label, value in choices:
            self.format_combo.addItem(label, value)
        self._select_data(self.format_combo, previous or self.config.get("download.default_format", "mp4"))
        audio = kind in {"audio", "mp3"}
        self.quality_combo.setEnabled(not audio)
        self.download_subtitle.setEnabled(not audio)
        self.embed_subtitle.setEnabled(not audio)
        if kind == "video_subs":
            self.download_subtitle.setChecked(True)

    def _apply_gallery_options(self, info: dict[str, Any]) -> None:
        """Lock options to gallery mode and describe animated resources honestly."""
        motion_count = int(info.get("motion_count") or 0)
        gif_count = int(info.get("gif_count") or 0)
        if motion_count:
            type_label = "实况图（原图 + 动态 MP4）"
            format_label = "原图 + MP4"
        elif gif_count:
            type_label = "GIF / 动图（全部）"
            format_label = "按原格式保存"
        else:
            type_label = "图集图片（全部）"
            format_label = "按原格式保存"
        self._gallery_mode = True
        self.type_combo.blockSignals(True)
        self.type_combo.clear()
        self.type_combo.addItem(type_label, "gallery")
        self.type_combo.blockSignals(False)
        self.format_combo.blockSignals(True)
        self.format_combo.clear()
        self.format_combo.addItem(format_label, "jpg")
        self.format_combo.blockSignals(False)
        for widget in self._option_widgets():
            widget.setEnabled(False)

    def _restore_video_options(self) -> None:
        """Rebuild the standard video/audio options after leaving gallery mode."""
        self._gallery_mode = False
        self.type_combo.blockSignals(True)
        self.type_combo.clear()
        for label, value in (
            ("视频", "video"),
            ("视频 + 字幕", "video_subs"),
            ("仅音频", "audio"),
            ("MP3", "mp3"),
        ):
            self.type_combo.addItem(label, value)
        self.type_combo.blockSignals(False)
        for widget in self._option_widgets():
            widget.setEnabled(True)
        if self._default_format in {"mp3", "flac"}:
            self._select_data(
                self.type_combo, "mp3" if self._default_format == "mp3" else "audio"
            )
        self._update_format_choices()
        self._select_data(self.format_combo, self._default_format)
        self._select_data(self.quality_combo, self._default_quality)
        self.language_input.setText(self._default_language)
        self.download_subtitle.setChecked(self._default_sub_download)
        self.embed_subtitle.setChecked(self._default_sub_embed)

    def _option_widgets(self) -> tuple:
        return (
            self.type_combo,
            self.quality_combo,
            self.format_combo,
            self.download_subtitle,
            self.embed_subtitle,
            self.language_input,
        )

    @Slot()
    def parse_url(self) -> None:
        original_text = self.url_input.text().strip()
        url = extract_media_url(original_text)
        if not url:
            QMessageBox.information(
                self,
                "未识别到链接",
                "请粘贴视频链接或包含视频链接的分享文本。",
            )
            return
        if self._parse_thread and self._parse_thread.isRunning():
            return
        if self._gallery_mode:
            self._restore_video_options()
        if url != original_text:
            self.url_input.setText(url)
        self.parse_button.setEnabled(False)
        self.parse_button.setText("解析中…")
        self.video_title.setText("正在获取视频信息…")
        thread = QThread(self)
        worker = ParseWorker(url, self.config.snapshot())
        worker.moveToThread(thread)
        thread.started.connect(worker.run)
        worker.finished.connect(self._parse_succeeded)
        worker.failed.connect(self._parse_failed)
        worker.cancelled.connect(self._parse_cancelled)
        worker.finished.connect(thread.quit)
        worker.failed.connect(thread.quit)
        worker.cancelled.connect(thread.quit)
        thread.finished.connect(worker.deleteLater)
        thread.finished.connect(thread.deleteLater)
        thread.finished.connect(self._parse_stopped)
        self._parse_thread = thread
        self._parse_worker = worker
        thread.start()

    @Slot(dict)
    def _parse_succeeded(self, info: dict[str, Any]) -> None:
        # A completion signal can already be queued when the clear button is
        # clicked. Never repopulate the card with stale data after cancellation.
        if not self.url_input.text().strip() or (
            self._parse_worker is not None and self._parse_worker.is_cancelled()
        ):
            self._reset_parse_preview()
            return
        self.video_info = info
        self._parsed_url = str(info.get("webpage_url") or info.get("original_url") or "")
        self.video_title.setText(info["title"])
        if info.get("is_gallery"):
            self._apply_gallery_options(info)
            image_count = int(info.get("image_count") or 0)
            motion_count = int(info.get("motion_count") or 0)
            gif_count = int(info.get("gif_count") or 0)
            if motion_count == image_count and motion_count:
                media_summary = f"实况图 · {image_count} 张（原图 + 动态 MP4）"
            elif motion_count:
                media_summary = f"图集 · {image_count} 张（其中 {motion_count} 张实况）"
            elif gif_count:
                media_summary = f"GIF / 动图 · {image_count} 张"
            else:
                media_summary = f"图集 · {image_count} 张图片"
            self.video_meta.setText(
                f'作者 {info.get("uploader", "--")}    {media_summary}'
                f'    上传 {self._display_upload_date(info.get("upload_date", ""))}'
            )
        else:
            if self._gallery_mode:
                self._restore_video_options()
            best = f'{info.get("best_height")}p' if info.get("best_height") else "--"
            self.video_meta.setText(
                f'作者 {info.get("uploader", "--")}    时长 {human_duration(info.get("duration"))}'
                f'    最高 {best}    估算 {human_bytes(info.get("estimated_size"))}'
                f'    上传 {self._display_upload_date(info.get("upload_date", ""))}'
                f'{"    Cookie 已失效，当前使用匿名模式" if info.get("cookie_fallback") else ""}'
            )
        self.video_meta.setToolTip("")
        description = info.get("description", "").replace("\n", " ").strip()
        self.video_description.setText(description[:240] or "暂无简介")
        self.filename_input.setText(safe_filename(info["title"]))
        self.url_input.setText(info.get("webpage_url") or info.get("original_url", ""))
        self._load_thumbnail(info.get("thumbnail", ""))

    @staticmethod
    def _display_upload_date(value: str) -> str:
        return f"{value[:4]}-{value[4:6]}-{value[6:8]}" if len(value) >= 8 else "--"

    @Slot(str)
    def _parse_failed(self, error: str) -> None:
        self.video_info = None
        self._parsed_url = ""
        self._set_thumbnail_placeholder("等待解析")
        self.video_title.setText("解析失败")
        self.video_meta.setText(error[:180])
        self.video_meta.setToolTip(error)
        self.video_description.setText("请检查链接、网络、代理设置和 yt-dlp 版本。")
        QMessageBox.warning(self, "解析失败", error)

    @Slot()
    def _parse_cancelled(self) -> None:
        if not self.url_input.text().strip():
            self._reset_parse_preview()
            return
        self.video_info = None
        self._parsed_url = ""
        self._set_thumbnail_placeholder("等待解析")
        self.video_title.setText("解析已取消")
        self.video_meta.setText("可以重新解析当前链接")
        self.video_meta.setToolTip("")
        self.video_description.setText("解析任务已停止。")

    @Slot()
    def _parse_stopped(self) -> None:
        self.parse_button.setEnabled(True)
        self.parse_button.setText("解析链接")
        self._parse_thread = None
        self._parse_worker = None

    def _set_thumbnail_placeholder(self, text: str) -> None:
        self.thumbnail_label.setPixmap(QPixmap())
        self.thumbnail_label.setText(text)

    def _load_thumbnail(self, url: str) -> None:
        if not url:
            self._set_thumbnail_placeholder("暂无封面")
            return
        cached = self._thumbnail_cache.get(url)
        if cached is not None:
            self.thumbnail_label.setPixmap(cached)
            return
        self._set_thumbnail_placeholder("封面加载中…")
        reply = self.network.get(QNetworkRequest(QUrl(url)))
        reply.finished.connect(lambda current=reply: self._thumbnail_loaded(current))

    def _thumbnail_loaded(self, reply: QNetworkReply) -> None:
        try:
            if reply.error() != QNetworkReply.NetworkError.NoError:
                self._set_thumbnail_placeholder("封面加载失败")
                logger.info(
                    "封面加载失败：%s（%s）",
                    reply.url().toString(),
                    reply.errorString(),
                )
                return
            pixmap = QPixmap()
            if not pixmap.loadFromData(reply.readAll()):
                self._set_thumbnail_placeholder("封面加载失败")
                return
            scaled = pixmap.scaled(
                self.thumbnail_label.size(),
                Qt.AspectRatioMode.KeepAspectRatioByExpanding,
                Qt.TransformationMode.SmoothTransformation,
            )
            self._thumbnail_cache[reply.url().toString()] = scaled
            while len(self._thumbnail_cache) > 24:
                self._thumbnail_cache.popitem(last=False)
            self.thumbnail_label.setPixmap(scaled)
        finally:
            reply.deleteLater()

    def _browse_directory(self) -> None:
        selected = QFileDialog.getExistingDirectory(self, "选择保存位置", self.path_input.text())
        if selected:
            self.path_input.setText(selected)

    @Slot()
    def start_download(self) -> None:
        if not self.video_info:
            QMessageBox.information(self, "尚未解析", "请先解析视频链接。")
            return
        if self._url_edited_since_parse():
            box = QMessageBox(self)
            box.setWindowTitle("链接已修改")
            box.setIcon(QMessageBox.Icon.Warning)
            box.setText("输入框中的链接与已解析的视频不一致。")
            box.setInformativeText("建议先重新解析，确保下载的是你想要的视频。")
            reparse = box.addButton("重新解析", QMessageBox.ButtonRole.AcceptRole)
            keep = box.addButton("仍下载已解析视频", QMessageBox.ButtonRole.NoRole)
            box.addButton("取消", QMessageBox.ButtonRole.RejectRole)
            box.setDefaultButton(reparse)
            box.exec()
            clicked = box.clickedButton()
            if clicked is reparse:
                self.parse_url()
                return
            if clicked is not keep:
                return
        output_dir = Path(self.path_input.text().strip()).expanduser()
        if self.config.get("download.auto_classify", False):
            output_dir /= site_directory(self.video_info.get("site", "Other"))
        filename = self.filename_input.text().strip() or "%(title)s"
        is_gallery = bool(self.video_info.get("is_gallery"))
        file_format = str(self.format_combo.currentData())
        if not is_gallery and file_format == "webm" and not self._has_native_webm_video():
            if not self._confirm_mp4_fallback():
                return
            self._select_data(self.format_combo, "mp4")
            file_format = "mp4"
        conflict_action = self.config.get("download.conflict_action", "rename")
        if is_gallery:
            # Gallery results are folders named after the filename field.
            if "%(" in filename:
                filename = safe_filename(self.video_info["title"])
            else:
                filename = safe_filename(filename)
            target = output_dir / filename
            if target.exists():
                decision = self._ask_conflict(target)
                if decision in {"cancel", "skip"}:
                    return
                conflict_action = decision
                if decision == "rename":
                    filename = unique_directory_name(output_dir, filename)
        elif "%(" not in filename:
            filename = safe_filename(filename)
            target = output_dir / f"{filename}.{file_format}"
            if target.exists():
                decision = self._ask_conflict(target)
                if decision in {"cancel", "skip"}:
                    return
                conflict_action = decision
                if decision == "rename":
                    filename = unique_filename(output_dir, filename, file_format)

        languages = [part.strip() for part in self.language_input.text().split(",") if part.strip()]
        download_type = str(self.type_combo.currentData())
        if (
            not is_gallery
            and (self.download_subtitle.isChecked() or download_type == "video_subs")
            and languages
        ):
            invalid = [item for item in languages if not LANGUAGE_CODE.fullmatch(item)]
            if invalid:
                answer = QMessageBox.question(
                    self,
                    "字幕语言代码可能无效",
                    f"以下字幕语言代码看起来无效：{', '.join(invalid)}\n\n"
                    "无效的代码可能导致下载不到字幕。是否仍要继续？",
                    QMessageBox.StandardButton.Yes | QMessageBox.StandardButton.No,
                    QMessageBox.StandardButton.No,
                )
                if answer != QMessageBox.StandardButton.Yes:
                    return
        task = DownloadTask(
            url=self.video_info.get("webpage_url") or self.url_input.text().strip(),
            title=self.video_info["title"],
            output_dir=str(output_dir.resolve()),
            filename=filename,
            download_type="gallery" if is_gallery else download_type,
            quality="best" if is_gallery else str(self.quality_combo.currentData()),
            file_format="jpg" if is_gallery else file_format,
            subtitle_download=False if is_gallery else self.download_subtitle.isChecked(),
            subtitle_embed=False if is_gallery else self.embed_subtitle.isChecked(),
            subtitle_languages=languages,
            site=self.video_info.get("site", "Other"),
            thumbnail=self.video_info.get("thumbnail", ""),
            info=self.video_info,
            webm_native=None if is_gallery else self._has_native_webm_video(),
            conflict_action=conflict_action,
            image_count=int(self.video_info.get("image_count") or 0) if is_gallery else 0,
        )
        self.queue.add_task(task)

    def _url_edited_since_parse(self) -> bool:
        current = extract_media_url(self.url_input.text().strip())
        if not current or not self._parsed_url:
            return False
        return current != self._parsed_url

    def _has_native_webm_video(self, info: dict[str, Any] | None = None) -> bool:
        info = info or self.video_info
        if not info:
            return False
        compatible_codecs = ("vp8", "vp9", "av1", "av01")
        return any(
            str(item.get("ext") or "").lower() == "webm"
            and str(item.get("vcodec") or "").lower().startswith(compatible_codecs)
            for item in info.get("formats") or []
        )

    def _task_has_native_webm(self, task: DownloadTask) -> bool:
        if task.webm_native is not None:
            return task.webm_native
        return self._has_native_webm_video(task.info)

    def _confirm_mp4_fallback(self) -> bool:
        box = QMessageBox(self)
        box.setWindowTitle("源视频不支持直接输出 WEBM")
        box.setIcon(QMessageBox.Icon.Warning)
        box.setText("该视频只提供 H.264/AAC 等非 WEBM 编码。")
        box.setInformativeText(
            "直接合并为 WEBM 会导致 FFmpeg 失败；转码耗时较长。建议改用兼容且无需转码的 MP4。"
        )
        use_mp4 = box.addButton("改用 MP4", QMessageBox.ButtonRole.AcceptRole)
        box.addButton("取消下载", QMessageBox.ButtonRole.RejectRole)
        box.setDefaultButton(use_mp4)
        box.exec()
        return box.clickedButton() is use_mp4

    def _ask_conflict(self, target: Path) -> str:
        kind = "文件夹" if target.is_dir() else "文件"
        box = QMessageBox(self)
        box.setWindowTitle(f"{kind}已存在")
        box.setText(f"目标{kind}已存在：\n{target.name}")
        box.setInformativeText("请选择本次任务的处理方式。")
        overwrite = box.addButton("覆盖", QMessageBox.ButtonRole.DestructiveRole)
        rename = box.addButton("自动重命名", QMessageBox.ButtonRole.AcceptRole)
        skip = box.addButton("跳过", QMessageBox.ButtonRole.RejectRole)
        cancel = box.addButton("取消", QMessageBox.ButtonRole.NoRole)
        box.setDefaultButton(rename)
        box.exec()
        clicked = box.clickedButton()
        if clicked is overwrite:
            return "overwrite"
        if clicked is rename:
            return "rename"
        if clicked is skip:
            return "skip"
        if clicked is cancel:
            return "cancel"
        return "cancel"

    @Slot(dict)
    def _task_added(self, task: dict[str, Any]) -> None:
        self.empty_tasks.hide()
        card = TaskCard(task)
        card.action_requested.connect(self._task_action)
        self.task_cards[task["task_id"]] = card
        self.tasks_layout.insertWidget(0, card)
        self._update_task_count()

    @Slot(dict)
    def _task_updated(self, task: dict[str, Any]) -> None:
        card = self.task_cards.get(task["task_id"])
        if card:
            card.update_task(task)
            self._update_task_count()

    @Slot(str)
    def _task_removed(self, task_id: str) -> None:
        card = self.task_cards.pop(task_id, None)
        if card:
            card.deleteLater()
        self.empty_tasks.setVisible(not self.task_cards)
        self._update_task_count()

    @Slot(str)
    def _cleanup_failed(self, message: str) -> None:
        QMessageBox.warning(self, "文件清理不完整", message)

    @Slot()
    def _clear_finished_tasks(self) -> None:
        self.queue.clear_finished()

    def _update_task_count(self) -> None:
        active = sum(card._status in RUNNING_STATUSES for card in self.task_cards.values())
        finished = len(self.task_cards) - active
        if active and finished:
            text = f"{active} 个进行中 · {finished} 个已结束"
        elif active:
            text = f"{active} 个进行中"
        elif finished:
            text = f"{finished} 个已结束"
        else:
            text = "0 个任务"
        self.task_count_label.setText(text)
        self.clear_finished_button.setVisible(finished > 0)

    @Slot(str, str)
    def _task_action(self, task_id: str, action: str) -> None:
        if action == "pause":
            self.queue.pause(task_id)
        elif action == "resume":
            self.queue.resume(task_id)
        elif action == "cancel":
            self.queue.cancel(task_id)
        elif action == "retry":
            task = self.queue.task(task_id)
            if not task:
                return
            if task.file_format == "webm" and not self._task_has_native_webm(task):
                if not self._confirm_mp4_fallback():
                    return
                task.file_format = "mp4"
            card = self.task_cards.get(task_id)
            if card:
                self.tasks_layout.removeWidget(card)
                self.tasks_layout.insertWidget(0, card)
            self.queue.retry(task_id)
        elif action == "delete":
            task = self.queue.task(task_id)
            if not task:
                return
            answer = QMessageBox.question(
                self,
                "删除任务及文件",
                "将从当前任务和历史记录中移除此任务，并删除它的成品文件与临时文件。\n\n"
                "此操作不可撤销，是否继续？",
                QMessageBox.StandardButton.Yes | QMessageBox.StandardButton.No,
                QMessageBox.StandardButton.No,
            )
            if answer == QMessageBox.StandardButton.Yes:
                self.queue.remove(task_id)
        elif action == "open":
            task = self.queue.task(task_id)
            if task:
                path = Path(task.result_path)
                directory = path.parent if path.suffix else Path(task.output_dir)
                QDesktopServices.openUrl(QUrl.fromLocalFile(str(directory)))

    def enqueue_from_history(self, record: dict[str, Any]) -> None:
        import json

        try:
            options = json.loads(record.get("options_json") or "{}")
        except json.JSONDecodeError:
            options = {}
        output_dir = options.get("output_dir") or str(Path(record.get("save_path", "")).parent)
        task = DownloadTask(
            url=record.get("url", ""),
            title=record.get("title", "未命名"),
            output_dir=output_dir,
            filename=options.get("filename") or safe_filename(record.get("title", "video")),
            download_type=options.get("download_type") or "video",
            quality=options.get("quality") or "best",
            file_format=options.get("file_format") or "mp4",
            subtitle_download=bool(options.get("subtitle_download")),
            subtitle_embed=bool(options.get("subtitle_embed")),
            subtitle_languages=options.get("subtitle_languages") or ["zh-Hans", "en"],
            site=record.get("site", "Other"),
            thumbnail=record.get("thumbnail", ""),
            conflict_action=self.config.get("download.conflict_action", "rename"),
            image_count=int(options.get("image_count") or 0),
        )
        self.queue.add_task(task)

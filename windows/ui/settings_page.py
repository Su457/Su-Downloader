from __future__ import annotations

import json
import logging
from pathlib import Path

from PySide6.QtCore import Qt, QUrl, Signal, Slot
from PySide6.QtNetwork import QNetworkAccessManager, QNetworkReply, QNetworkRequest
from PySide6.QtWidgets import (
    QCheckBox,
    QButtonGroup,
    QComboBox,
    QFileDialog,
    QGridLayout,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QMessageBox,
    QPlainTextEdit,
    QPushButton,
    QScrollArea,
    QVBoxLayout,
    QWidget,
)

from config.settings import ConfigManager
from core.formatter import apply_advanced_options, parse_rate
from ui.components import GlassCard, GlassComboBox, GlassSpinBox
from ui.theme import normalize_theme_mode


logger = logging.getLogger("su_downloader")


class SettingsPage(QWidget):
    """Application settings editor backed by :class:`ConfigManager`."""

    settings_saved = Signal(dict)

    THEME_CHOICES = (
        ("跟随系统", "system"),
        ("深色", "dark"),
        ("浅色", "light"),
    )

    QUALITY_CHOICES = (
        ("自动最佳", "best"),
        ("4K · 2160p", "2160"),
        ("2K · 1440p", "1440"),
        ("Full HD · 1080p", "1080"),
        ("HD · 720p", "720"),
        ("SD · 480p", "480"),
    )
    FORMAT_CHOICES = (
        ("MP4", "mp4"),
        ("MKV", "mkv"),
        ("WEBM", "webm"),
        ("MP3", "mp3"),
        ("FLAC", "flac"),
    )
    CONFLICT_CHOICES = (
        ("自动重命名", "rename"),
        ("覆盖现有文件", "overwrite"),
        ("跳过下载", "skip"),
    )
    PROXY_CHOICES = (
        ("HTTP", "http"),
        ("HTTPS", "https"),
        ("SOCKS4", "socks4"),
        ("SOCKS5", "socks5"),
    )
    BROWSER_CHOICES = (
        ("不使用浏览器 Cookie", ""),
        ("Microsoft Edge", "edge"),
        ("Google Chrome", "chrome"),
        ("Mozilla Firefox", "firefox"),
        ("Brave", "brave"),
        ("Chromium", "chromium"),
        ("Vivaldi", "vivaldi"),
        ("Opera", "opera"),
    )

    def __init__(self, config: ConfigManager, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.config = config
        self._network = QNetworkAccessManager(self)
        self._ytdlp_version = ""
        self._build_ui()
        self.refresh()

    def _build_ui(self) -> None:
        outer = QVBoxLayout(self)
        outer.setContentsMargins(28, 24, 28, 24)
        outer.setSpacing(17)

        title = QLabel("设置")
        title.setObjectName("PageTitle")
        outer.addWidget(title)

        subtitle = QLabel("管理默认下载规则、网络代理与高级工具。")
        subtitle.setObjectName("PageSubtitle")
        outer.addWidget(subtitle)

        scroll = QScrollArea()
        scroll.setWidgetResizable(True)
        scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)

        content = QWidget()
        content_layout = QVBoxLayout(content)
        content_layout.setContentsMargins(0, 3, 6, 10)
        content_layout.setSpacing(16)

        content_layout.addWidget(self._build_appearance_card())
        content_layout.addWidget(self._build_download_card())
        content_layout.addWidget(self._build_network_card())
        content_layout.addWidget(self._build_advanced_card())
        content_layout.addWidget(self._build_about_card())
        content_layout.addStretch()

        scroll.setWidget(content)
        outer.addWidget(scroll, 1)

        actions = QHBoxLayout()
        self.status_label = QLabel()
        self.status_label.setObjectName("Muted")
        actions.addWidget(self.status_label, 1)

        reload_button = QPushButton("撤销未保存更改")
        reload_button.clicked.connect(self.refresh)
        actions.addWidget(reload_button)

        self.save_button = QPushButton("保存设置")
        self.save_button.setObjectName("PrimaryButton")
        self.save_button.setMinimumWidth(130)
        self.save_button.clicked.connect(self.save_settings)
        actions.addWidget(self.save_button)
        outer.addLayout(actions)

    def _build_appearance_card(self) -> GlassCard:
        card = GlassCard()
        layout = QVBoxLayout(card)
        layout.setContentsMargins(18, 17, 18, 18)
        layout.setSpacing(12)

        title = QLabel("外观")
        title.setObjectName("SectionTitle")
        layout.addWidget(title)

        description = QLabel("选择深色、浅色，或随 Windows 外观自动切换。")
        description.setObjectName("Muted")
        layout.addWidget(description)

        row = QHBoxLayout()
        row.setSpacing(14)
        row.addWidget(QLabel("主题模式"))

        segmented = QWidget()
        segmented.setObjectName("SegmentedControl")
        segment_layout = QHBoxLayout(segmented)
        segment_layout.setContentsMargins(3, 3, 3, 3)
        segment_layout.setSpacing(2)
        self.theme_group = QButtonGroup(self)
        self.theme_group.setExclusive(True)
        self._theme_buttons: dict[str, QPushButton] = {}
        for index, (label, value) in enumerate(self.THEME_CHOICES):
            button = QPushButton(label)
            button.setObjectName("SegmentButton")
            button.setCheckable(True)
            button.setCursor(Qt.CursorShape.PointingHandCursor)
            self.theme_group.addButton(button, index)
            self._theme_buttons[value] = button
            segment_layout.addWidget(button)
        row.addWidget(segmented)
        row.addStretch()
        layout.addLayout(row)

        note = QLabel("保存后立即应用；跟随系统模式会在 Windows 深浅色切换时同步更新。")
        note.setObjectName("Muted")
        layout.addWidget(note)
        return card

    def _build_download_card(self) -> GlassCard:
        card = GlassCard()
        layout = QVBoxLayout(card)
        layout.setContentsMargins(18, 17, 18, 18)
        layout.setSpacing(13)

        title = QLabel("下载设置")
        title.setObjectName("SectionTitle")
        layout.addWidget(title)

        description = QLabel("这些选项会作为新建下载任务的默认值。")
        description.setObjectName("Muted")
        layout.addWidget(description)

        grid = QGridLayout()
        grid.setHorizontalSpacing(14)
        grid.setVerticalSpacing(11)
        grid.setColumnStretch(1, 1)
        grid.setColumnStretch(3, 1)

        grid.addWidget(QLabel("默认目录"), 0, 0)
        directory_row = QHBoxLayout()
        self.directory_input = QLineEdit()
        self.directory_input.setPlaceholderText(r"D:\Videos")
        self.directory_input.setClearButtonEnabled(True)
        directory_row.addWidget(self.directory_input, 1)
        browse_directory_button = QPushButton("浏览")
        browse_directory_button.clicked.connect(self._browse_directory)
        directory_row.addWidget(browse_directory_button)
        grid.addLayout(directory_row, 0, 1, 1, 3)

        grid.addWidget(QLabel("默认画质"), 1, 0)
        self.quality_combo = GlassComboBox()
        for label, value in self.QUALITY_CHOICES:
            self.quality_combo.addItem(label, value)
        grid.addWidget(self.quality_combo, 1, 1)

        grid.addWidget(QLabel("默认格式"), 1, 2)
        self.format_combo = GlassComboBox()
        for label, value in self.FORMAT_CHOICES:
            self.format_combo.addItem(label, value)
        grid.addWidget(self.format_combo, 1, 3)

        grid.addWidget(QLabel("同时下载"), 2, 0)
        self.concurrent_spin = GlassSpinBox()
        self.concurrent_spin.setRange(1, 10)
        self.concurrent_spin.setSuffix(" 个任务")
        self.concurrent_spin.setToolTip("较高的并发数会占用更多带宽与系统资源。")
        grid.addWidget(self.concurrent_spin, 2, 1)

        grid.addWidget(QLabel("失败重试"), 2, 2)
        self.retries_spin = GlassSpinBox()
        self.retries_spin.setRange(0, 20)
        self.retries_spin.setSuffix(" 次")
        grid.addWidget(self.retries_spin, 2, 3)

        grid.addWidget(QLabel("文件冲突"), 3, 0)
        self.conflict_combo = GlassComboBox()
        for label, value in self.CONFLICT_CHOICES:
            self.conflict_combo.addItem(label, value)
        grid.addWidget(self.conflict_combo, 3, 1)

        self.auto_classify_check = QCheckBox("按来源网站自动分类")
        self.auto_classify_check.setToolTip(
            "在默认目录下自动创建 YouTube、Bilibili、Twitter 或 Other 子目录。"
        )
        grid.addWidget(self.auto_classify_check, 3, 2, 1, 2)

        grid.addWidget(QLabel("下载限速"), 4, 0)
        self.rate_limit_input = QLineEdit()
        self.rate_limit_input.setPlaceholderText("留空或 0 表示不限速，例如 5M、512K")
        self.rate_limit_input.setToolTip("限制每个下载任务的速度。")
        grid.addWidget(self.rate_limit_input, 4, 1)

        layout.addLayout(grid)
        return card

    def _build_network_card(self) -> GlassCard:
        card = GlassCard()
        layout = QVBoxLayout(card)
        layout.setContentsMargins(18, 17, 18, 18)
        layout.setSpacing(13)

        header = QHBoxLayout()
        title = QLabel("网络与认证")
        title.setObjectName("SectionTitle")
        header.addWidget(title)
        header.addStretch()
        self.proxy_enabled_check = QCheckBox("启用代理")
        self.proxy_enabled_check.toggled.connect(self._update_proxy_controls)
        header.addWidget(self.proxy_enabled_check)
        layout.addLayout(header)

        description = QLabel(
            "代理与 Cookie 仅用于链接解析和下载。YouTube 提示机器人验证时，请选择已登录的浏览器。"
        )
        description.setObjectName("Muted")
        layout.addWidget(description)

        grid = QGridLayout()
        grid.setHorizontalSpacing(14)
        grid.setVerticalSpacing(11)
        grid.setColumnStretch(3, 1)

        self.proxy_type_label = QLabel("代理类型")
        grid.addWidget(self.proxy_type_label, 0, 0)
        self.proxy_type_combo = GlassComboBox()
        for label, value in self.PROXY_CHOICES:
            self.proxy_type_combo.addItem(label, value)
        self.proxy_type_combo.currentIndexChanged.connect(self._update_proxy_placeholder)
        grid.addWidget(self.proxy_type_combo, 0, 1)

        self.proxy_url_label = QLabel("代理地址")
        grid.addWidget(self.proxy_url_label, 0, 2)
        self.proxy_url_input = QLineEdit()
        self.proxy_url_input.setClearButtonEnabled(True)
        self.proxy_url_input.setToolTip("可包含用户名和密码，例如 http://user:pass@127.0.0.1:7890")
        grid.addWidget(self.proxy_url_input, 0, 3)

        grid.addWidget(QLabel("浏览器 Cookie"), 1, 0)
        self.cookie_browser_combo = GlassComboBox()
        for label, value in self.BROWSER_CHOICES:
            self.cookie_browser_combo.addItem(label, value)
        self.cookie_browser_combo.setToolTip("读取所选浏览器当前用户的 Cookie；使用前建议关闭浏览器。")
        grid.addWidget(self.cookie_browser_combo, 1, 1)

        grid.addWidget(QLabel("Cookie 文件"), 1, 2)
        cookie_row = QHBoxLayout()
        self.cookie_file_input = QLineEdit()
        self.cookie_file_input.setPlaceholderText("可选：Netscape 格式的 cookies.txt")
        self.cookie_file_input.setClearButtonEnabled(True)
        cookie_row.addWidget(self.cookie_file_input, 1)
        browse_cookie_button = QPushButton("选择文件")
        browse_cookie_button.clicked.connect(self._browse_cookie_file)
        cookie_row.addWidget(browse_cookie_button)
        grid.addLayout(cookie_row, 1, 3)

        layout.addLayout(grid)
        return card

    def _build_advanced_card(self) -> GlassCard:
        card = GlassCard()
        layout = QVBoxLayout(card)
        layout.setContentsMargins(18, 17, 18, 18)
        layout.setSpacing(11)

        title = QLabel("高级设置")
        title.setObjectName("SectionTitle")
        layout.addWidget(title)

        ffmpeg_label = QLabel("FFmpeg 位置")
        layout.addWidget(ffmpeg_label)
        ffmpeg_row = QHBoxLayout()
        self.ffmpeg_input = QLineEdit()
        self.ffmpeg_input.setPlaceholderText("留空时使用系统 PATH 中的 FFmpeg")
        self.ffmpeg_input.setClearButtonEnabled(True)
        ffmpeg_row.addWidget(self.ffmpeg_input, 1)
        browse_ffmpeg_button = QPushButton("选择文件")
        browse_ffmpeg_button.clicked.connect(self._browse_ffmpeg)
        ffmpeg_row.addWidget(browse_ffmpeg_button)
        layout.addLayout(ffmpeg_row)

        version_row = QHBoxLayout()
        self.ytdlp_version_label = QLabel("当前 yt-dlp 版本：未知")
        self.ytdlp_version_label.setObjectName("Muted")
        version_row.addWidget(self.ytdlp_version_label, 1)
        self.check_update_button = QPushButton("检查 yt-dlp 更新")
        self.check_update_button.clicked.connect(self._check_ytdlp_update)
        version_row.addWidget(self.check_update_button)
        layout.addLayout(version_row)

        args_header = QHBoxLayout()
        args_label = QLabel("yt-dlp 高级参数")
        args_header.addWidget(args_label)
        args_header.addStretch()
        args_hint = QLabel("使用命令行参数格式，可用空格或换行分隔")
        args_hint.setObjectName("Muted")
        args_header.addWidget(args_hint)
        layout.addLayout(args_header)

        self.advanced_args_input = QPlainTextEdit()
        self.advanced_args_input.setPlaceholderText(
            "--embed-thumbnail\n--add-metadata\n--write-subs"
        )
        self.advanced_args_input.setTabChangesFocus(True)
        self.advanced_args_input.setMinimumHeight(105)
        self.advanced_args_input.setToolTip(
            "支持常用的元数据、字幕、重试、限速与超时参数。"
        )
        layout.addWidget(self.advanced_args_input)
        return card

    def _build_about_card(self) -> GlassCard:
        card = GlassCard()
        layout = QVBoxLayout(card)
        layout.setContentsMargins(18, 17, 18, 18)
        layout.setSpacing(10)

        title = QLabel("关于与免责声明")
        title.setObjectName("SectionTitle")
        layout.addWidget(title)

        summary = QLabel("Su Downloader · Windows 桌面版（基于 Python、PySide6、yt-dlp 与 FFmpeg）")
        summary.setObjectName("Muted")
        summary.setWordWrap(True)
        layout.addWidget(summary)

        disclaimer = QLabel(
            "1. 本应用为开源的本地媒体下载管理工具，仅用于技术学习与个人合法内容管理，与任何第三方平台均无隶属或合作关系。\n"
            "2. 请仅下载您拥有版权、获得合法授权或平台允许保存的内容，切勿用于侵权、绕过 DRM/付费限制或违反平台条款与当地法律的用途。\n"
            "3. 凭据与下载记录保存在本机。解析和下载时，可能向目标站点发送该站点的 Cookie，并访问第三方服务。\n"
            "4. 本应用按“现状”提供，不附带任何担保；使用本应用产生的后果与责任由使用者自行承担。"
        )
        disclaimer.setWordWrap(True)
        disclaimer.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        layout.addWidget(disclaimer)
        return card

    @staticmethod
    def _select_data(combo: QComboBox, value: object) -> None:
        index = combo.findData(value)
        if index >= 0:
            combo.setCurrentIndex(index)

    @Slot()
    def refresh(self) -> None:
        """Discard unsaved edits and reload values from the config manager."""

        theme_mode = normalize_theme_mode(self.config.get("appearance.theme_mode", "system"))
        self._theme_buttons[theme_mode].setChecked(True)
        self.directory_input.setText(str(self.config.get("download.default_directory", "downloads")))
        self._select_data(
            self.quality_combo, str(self.config.get("download.default_quality", "best"))
        )
        self._select_data(
            self.format_combo, str(self.config.get("download.default_format", "mp4"))
        )
        self.concurrent_spin.setValue(int(self.config.get("download.max_concurrent", 2)))
        self.retries_spin.setValue(int(self.config.get("download.retries", 3)))
        self.auto_classify_check.setChecked(
            bool(self.config.get("download.auto_classify", False))
        )
        self._select_data(
            self.conflict_combo, str(self.config.get("download.conflict_action", "rename"))
        )

        self.proxy_enabled_check.setChecked(bool(self.config.get("network.proxy_enabled", False)))
        self._select_data(
            self.proxy_type_combo, str(self.config.get("network.proxy_type", "http"))
        )
        self.proxy_url_input.setText(str(self.config.get("network.proxy_url", "")))
        self._select_data(
            self.cookie_browser_combo,
            str(self.config.get("network.cookies_from_browser", "")),
        )
        self.cookie_file_input.setText(str(self.config.get("network.cookie_file", "")))

        self.rate_limit_input.setText(str(self.config.get("download.rate_limit", "")))
        self.advanced_args_input.setPlainText(str(self.config.get("advanced.yt_dlp_args", "")))
        self.ffmpeg_input.setText(str(self.config.get("advanced.ffmpeg_location", "")))
        self._update_proxy_controls(self.proxy_enabled_check.isChecked())
        self._refresh_ytdlp_version()
        self.status_label.clear()

    def _refresh_ytdlp_version(self) -> None:
        try:
            import yt_dlp

            self._ytdlp_version = str(yt_dlp.version.__version__)
        except ImportError:
            self._ytdlp_version = ""
        self.ytdlp_version_label.setText(
            f"当前 yt-dlp 版本：{self._ytdlp_version or '未安装'}"
        )

    @Slot()
    def _check_ytdlp_update(self) -> None:
        request = QNetworkRequest(
            QUrl("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest")
        )
        request.setRawHeader(b"User-Agent", b"Su-Downloader")
        self.check_update_button.setEnabled(False)
        self.ytdlp_version_label.setText("正在检查更新…")
        reply = self._network.get(request)
        reply.finished.connect(lambda current=reply: self._update_check_finished(current))

    def _update_check_finished(self, reply: QNetworkReply) -> None:
        try:
            if reply.error() != QNetworkReply.NetworkError.NoError:
                QMessageBox.warning(
                    self, "检查更新失败", f"无法获取最新版本信息：\n{reply.errorString()}"
                )
                return
            try:
                payload = json.loads(bytes(reply.readAll()).decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError):
                QMessageBox.warning(self, "检查更新失败", "返回的数据无法解析。")
                return
            latest = str(payload.get("tag_name") or "").strip()
            if not latest:
                QMessageBox.information(self, "检查更新", "未能获取最新版本号。")
            elif not self._ytdlp_version:
                QMessageBox.information(
                    self, "检查更新", f"最新版本为 {latest}，但当前环境未安装 yt-dlp。"
                )
            elif latest == self._ytdlp_version:
                QMessageBox.information(self, "检查更新", f"已是最新版本（{latest}）。")
            else:
                QMessageBox.information(
                    self,
                    "发现新版本",
                    f"当前版本 {self._ytdlp_version}，最新版本 {latest}。\n\n"
                    "可在项目目录运行以下命令升级：\n"
                    "python -m pip install --upgrade yt-dlp",
                )
        finally:
            reply.deleteLater()
            self.check_update_button.setEnabled(True)
            self._refresh_ytdlp_version()

    def _browse_directory(self) -> None:
        current = self.directory_input.text().strip()
        if current:
            start_directory = str(Path(current).expanduser())
        else:
            start_directory = str(self.config.resolved_download_directory())
        selected = QFileDialog.getExistingDirectory(self, "选择默认下载目录", start_directory)
        if selected:
            self.directory_input.setText(selected)

    def _browse_ffmpeg(self) -> None:
        current = Path(self.ffmpeg_input.text().strip()).expanduser()
        start_path = str(current.parent if current.is_file() else current)
        selected, _ = QFileDialog.getOpenFileName(
            self,
            "选择 FFmpeg 可执行文件",
            start_path,
            "FFmpeg (ffmpeg.exe ffmpeg);;可执行文件 (*.exe);;所有文件 (*)",
        )
        if selected:
            self.ffmpeg_input.setText(selected)

    def _browse_cookie_file(self) -> None:
        current = self.cookie_file_input.text().strip()
        start_path = str(Path(current).expanduser().parent) if current else ""
        selected, _ = QFileDialog.getOpenFileName(
            self,
            "选择 Cookie 文件",
            start_path,
            "Cookie 文件 (*.txt);;所有文件 (*)",
        )
        if selected:
            self.cookie_file_input.setText(selected)

    @Slot(bool)
    def _update_proxy_controls(self, enabled: bool) -> None:
        self.proxy_type_label.setEnabled(enabled)
        self.proxy_type_combo.setEnabled(enabled)
        self.proxy_url_label.setEnabled(enabled)
        self.proxy_url_input.setEnabled(enabled)
        self._update_proxy_placeholder()

    @Slot()
    def _update_proxy_placeholder(self) -> None:
        scheme = str(self.proxy_type_combo.currentData() or "http")
        self.proxy_url_input.setPlaceholderText(f"{scheme}://127.0.0.1:7890")

    def _validated_values(self) -> dict | None:
        directory = self.directory_input.text().strip()
        if not directory:
            QMessageBox.warning(self, "无法保存", "默认下载目录不能为空。")
            self.directory_input.setFocus()
            return None

        proxy_enabled = self.proxy_enabled_check.isChecked()
        proxy_type = str(self.proxy_type_combo.currentData() or "http")
        proxy_url = self.proxy_url_input.text().strip()
        if proxy_enabled and not proxy_url:
            QMessageBox.warning(self, "无法保存", "启用代理时必须填写代理地址。")
            self.proxy_url_input.setFocus()
            return None
        if proxy_url and "://" not in proxy_url:
            proxy_url = f"{proxy_type}://{proxy_url}"

        cookie_file = self.cookie_file_input.text().strip()
        if cookie_file and not Path(cookie_file).expanduser().is_file():
            QMessageBox.warning(self, "无法保存", "选择的 Cookie 文件不存在。")
            self.cookie_file_input.setFocus()
            return None

        rate_limit = self.rate_limit_input.text().strip()
        if rate_limit and rate_limit != "0":
            try:
                parse_rate(rate_limit)
            except ValueError as exc:
                QMessageBox.warning(self, "无法保存", str(exc))
                self.rate_limit_input.setFocus()
                return None

        ffmpeg_location = self.ffmpeg_input.text().strip()
        if ffmpeg_location:
            ffmpeg_path = Path(ffmpeg_location).expanduser()
            if not ffmpeg_path.exists():
                QMessageBox.warning(
                    self, "无法保存", "FFmpeg 路径不存在，请重新选择或留空使用系统 PATH。"
                )
                self.ffmpeg_input.setFocus()
                return None
            if ffmpeg_path.is_dir() and not any(
                (ffmpeg_path / name).exists() for name in ("ffmpeg.exe", "ffmpeg")
            ):
                QMessageBox.warning(self, "无法保存", "所选目录中未找到 ffmpeg 可执行文件。")
                self.ffmpeg_input.setFocus()
                return None

        advanced_args = self.advanced_args_input.toPlainText().strip()
        try:
            apply_advanced_options({}, advanced_args)
        except (TypeError, ValueError) as exc:
            QMessageBox.warning(self, "高级参数无效", str(exc))
            self.advanced_args_input.setFocus()
            return None

        return {
            "appearance": {
                "theme_mode": next(
                    (
                        mode
                        for mode, button in self._theme_buttons.items()
                        if button.isChecked()
                    ),
                    "system",
                ),
            },
            "download": {
                "default_directory": directory,
                "default_quality": str(self.quality_combo.currentData() or "best"),
                "default_format": str(self.format_combo.currentData() or "mp4"),
                "max_concurrent": self.concurrent_spin.value(),
                "retries": self.retries_spin.value(),
                "auto_classify": self.auto_classify_check.isChecked(),
                "conflict_action": str(self.conflict_combo.currentData() or "rename"),
                "rate_limit": rate_limit,
            },
            "network": {
                "proxy_enabled": proxy_enabled,
                "proxy_type": proxy_type,
                "proxy_url": proxy_url,
                "cookies_from_browser": str(self.cookie_browser_combo.currentData() or ""),
                "cookie_file": cookie_file,
            },
            "advanced": {
                "yt_dlp_args": advanced_args,
                "ffmpeg_location": ffmpeg_location,
            },
        }

    @Slot()
    def save_settings(self) -> None:
        values = self._validated_values()
        if values is None:
            return
        try:
            self.config.update(values, save=True)
        except OSError as exc:
            QMessageBox.critical(self, "保存失败", f"无法写入配置文件：\n{exc}")
            return

        # Reflect normalized values (notably proxy schemes) in the editor.
        self.proxy_url_input.setText(values["network"]["proxy_url"])
        self.status_label.setText("设置已保存")
        logger.info("设置已保存")
        self.settings_saved.emit(self.config.snapshot())

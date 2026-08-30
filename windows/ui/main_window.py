from __future__ import annotations

import logging
from pathlib import Path
from typing import Any

from PySide6.QtCore import QEvent, QTimer, Qt, Slot
from PySide6.QtGui import QCloseEvent, QShowEvent
from PySide6.QtWidgets import (
    QApplication,
    QButtonGroup,
    QDialog,
    QHBoxLayout,
    QLabel,
    QMainWindow,
    QMenu,
    QMessageBox,
    QPushButton,
    QStackedWidget,
    QStyle,
    QSystemTrayIcon,
    QVBoxLayout,
    QWidget,
)

from config.settings import ConfigManager
from core.models import RUNNING_STATUSES, TERMINAL_STATUSES
from core.queue_manager import QueueManager
from database.database import HistoryDatabase
from ui.download_page import DownloadPage
from ui.history_page import HistoryPage
from ui.settings_page import SettingsPage
from ui.styles import build_app_palette, build_app_style
from ui.theme import (
    apply_windows_backdrop,
    apply_windows_dialog_frame,
    resolve_dark_theme,
)


logger = logging.getLogger("su_downloader")

PROJECT_ROOT = Path(__file__).resolve().parent.parent


class MainWindow(QMainWindow):
    """Top-level window and owner of the application's shared services."""

    def __init__(self) -> None:
        super().__init__()
        self.config = ConfigManager()
        self.database = HistoryDatabase(PROJECT_ROOT / "database" / "history.db")
        self.queue_manager = QueueManager(
            self.config.snapshot,
            self.database,
            max_concurrent=int(self.config.get("download.max_concurrent", 2)),
            parent=self,
        )

        self._closing_requested = False
        self._resources_closed = False
        self._close_attempts = 0
        self._notified_tasks: set[str] = set()
        self._nav_buttons: list[QPushButton] = []
        self.tray_icon: QSystemTrayIcon | None = None
        self._resolved_dark_theme = resolve_dark_theme(
            self.config.get("appearance.theme_mode", "system")
        )

        self.setWindowTitle("Su Downloader")
        self.setMinimumSize(1050, 680)
        self.resize(1280, 820)
        self._apply_theme(sync_native=False)
        self.setWindowIcon(self.style().standardIcon(QStyle.StandardPixmap.SP_ArrowDown))

        self._build_ui()
        self._connect_signals()
        self._create_tray_icon()
        self._show_page(0)
        self.queue_manager.restore_pending()

    def _build_ui(self) -> None:
        root = QWidget()
        root.setObjectName("AppRoot")
        root_layout = QHBoxLayout(root)
        root_layout.setContentsMargins(0, 0, 0, 0)
        root_layout.setSpacing(0)
        self.setCentralWidget(root)

        sidebar = QWidget()
        sidebar.setObjectName("Sidebar")
        sidebar.setFixedWidth(258)
        sidebar_layout = QVBoxLayout(sidebar)
        sidebar_layout.setContentsMargins(22, 26, 22, 22)
        sidebar_layout.setSpacing(10)

        brand_row = QHBoxLayout()
        brand_row.setSpacing(12)
        mark = QLabel("S")
        mark.setObjectName("BrandMark")
        mark.setAlignment(Qt.AlignmentFlag.AlignCenter)
        brand_row.addWidget(mark)
        brand = QLabel("Su Downloader")
        brand.setObjectName("Brand")
        brand_row.addWidget(brand, 1)
        sidebar_layout.addLayout(brand_row)
        sidebar_layout.addSpacing(25)

        self.nav_group = QButtonGroup(self)
        self.nav_group.setExclusive(True)
        for index, text in enumerate(("下载", "历史记录", "设置")):
            button = QPushButton(text)
            button.setObjectName("NavButton")
            button.setCheckable(True)
            button.setCursor(Qt.CursorShape.PointingHandCursor)
            button.clicked.connect(lambda _checked=False, page=index: self._show_page(page))
            self.nav_group.addButton(button, index)
            self._nav_buttons.append(button)
            sidebar_layout.addWidget(button)

        sidebar_layout.addStretch()
        version = QLabel("个人下载管理器\nPowered by yt-dlp + FFmpeg")
        version.setObjectName("Muted")
        version.setWordWrap(True)
        sidebar_layout.addWidget(version)
        root_layout.addWidget(sidebar)

        self.pages = QStackedWidget()
        self.download_page = DownloadPage(self.queue_manager, self.config)
        self.history_page = HistoryPage(self.database)
        self.settings_page = SettingsPage(self.config)
        self.pages.addWidget(self.download_page)
        self.pages.addWidget(self.history_page)
        self.pages.addWidget(self.settings_page)
        root_layout.addWidget(self.pages, 1)

    def _connect_signals(self) -> None:
        self.history_page.redownload_requested.connect(self._redownload_from_history)
        self.settings_page.settings_saved.connect(self._settings_saved)
        self.queue_manager.task_updated.connect(self._task_updated)
        app = QApplication.instance()
        if app is not None:
            color_scheme_changed = getattr(app.styleHints(), "colorSchemeChanged", None)
            if color_scheme_changed is not None:
                color_scheme_changed.connect(self._system_color_scheme_changed)
            app.installEventFilter(self)

    def _apply_theme(self, *, sync_native: bool = True) -> None:
        mode = self.config.get("appearance.theme_mode", "system")
        self._resolved_dark_theme = resolve_dark_theme(mode)
        app = QApplication.instance()
        if app is not None:
            app.setPalette(build_app_palette(self._resolved_dark_theme))
            app.setStyleSheet(build_app_style(self._resolved_dark_theme))
        if sync_native and self.isVisible():
            self._sync_native_material()

    def _sync_native_material(self) -> None:
        enabled = apply_windows_backdrop(self, self._resolved_dark_theme)
        if self.property("nativeMaterial") == enabled:
            return
        self.setProperty("nativeMaterial", enabled)
        self.style().unpolish(self)
        self.style().polish(self)
        self.update()

    def eventFilter(self, watched, event: QEvent) -> bool:  # noqa: N802 - Qt API
        if event.type() == QEvent.Type.Show and isinstance(watched, QDialog):
            apply_windows_dialog_frame(watched, self._resolved_dark_theme)
        return super().eventFilter(watched, event)

    @Slot()
    def _system_color_scheme_changed(self, *_args) -> None:
        if self.config.get("appearance.theme_mode", "system") == "system":
            self._apply_theme()

    def _create_tray_icon(self) -> None:
        if not QSystemTrayIcon.isSystemTrayAvailable():
            return
        self.tray_icon = QSystemTrayIcon(self.windowIcon(), self)
        self.tray_icon.setToolTip("Su Downloader")
        menu = QMenu(self)
        menu.addAction("显示主窗口", self._show_and_raise)
        menu.addAction("退出", self.close)
        self.tray_icon.setContextMenu(menu)
        self.tray_icon.activated.connect(self._tray_activated)
        self.tray_icon.show()

    def _show_and_raise(self) -> None:
        self.show()
        self.raise_()
        self.activateWindow()

    def _tray_activated(self, reason) -> None:
        if reason in (
            QSystemTrayIcon.ActivationReason.DoubleClick,
            QSystemTrayIcon.ActivationReason.Trigger,
        ):
            self._show_and_raise()

    @Slot(int)
    def _show_page(self, index: int) -> None:
        if not 0 <= index < self.pages.count():
            return
        self.pages.setCurrentIndex(index)
        self._nav_buttons[index].setChecked(True)
        if index == 1:
            self.history_page.refresh()
        elif index == 2:
            self.settings_page.refresh()

    @Slot(dict)
    def _redownload_from_history(self, record: dict[str, Any]) -> None:
        self.download_page.enqueue_from_history(record)
        self._show_page(0)

    @Slot(dict)
    def _settings_saved(self, _settings: dict[str, Any] | None = None) -> None:
        self.queue_manager.set_max_concurrent(
            int(self.config.get("download.max_concurrent", 2))
        )
        self.download_page.refresh_defaults()
        self._apply_theme()

    def showEvent(self, event: QShowEvent) -> None:  # noqa: N802 - Qt API
        super().showEvent(event)
        self._sync_native_material()

    @Slot(dict)
    def _task_updated(self, task: dict[str, Any]) -> None:
        status = str(task.get("status", ""))
        if status not in TERMINAL_STATUSES:
            return

        task_id = str(task.get("task_id", ""))
        if status == "completed" and task_id not in self._notified_tasks:
            self._notified_tasks.add(task_id)
            if self.tray_icon and self.tray_icon.isVisible():
                self.tray_icon.showMessage(
                    "下载完成",
                    str(task.get("title") or "任务已完成"),
                    QSystemTrayIcon.MessageIcon.Information,
                    4500,
                )

        # QueueManager writes the history row immediately after emitting this
        # update, so defer the query until control returns to the event loop.
        if not self._closing_requested:
            QTimer.singleShot(0, self._refresh_history_safely)

    def _refresh_history_safely(self) -> None:
        # Rebuilding the history table is expensive; skip it while hidden,
        # switching to the history page triggers a refresh anyway.
        if not self._resources_closed and self.pages.currentIndex() == 1:
            self.history_page.refresh()

    def _has_running_work(self) -> bool:
        if self.download_page.is_parsing():
            return True
        return any(task.status in RUNNING_STATUSES for task in self.queue_manager.tasks.values())

    def closeEvent(self, event: QCloseEvent) -> None:  # noqa: N802 - Qt API
        if self._resources_closed:
            event.accept()
            return

        if self._closing_requested:
            event.ignore()
            return

        if not self._has_running_work():
            self._close_resources()
            event.accept()
            return

        answer = QMessageBox.question(
            self,
            "退出 Su Downloader",
            "仍有下载或解析任务正在运行。退出会取消当前下载，未完成的任务会在下次"
            "启动时自动恢复，并等待后台线程安全结束。\n\n是否继续？",
            QMessageBox.StandardButton.Yes | QMessageBox.StandardButton.No,
            QMessageBox.StandardButton.No,
        )
        if answer != QMessageBox.StandardButton.Yes:
            event.ignore()
            return

        self._closing_requested = True
        self._close_attempts = 0
        self.setWindowTitle("Su Downloader — 正在安全退出…")
        self.setEnabled(False)
        self.download_page.cancel_parse()
        self.queue_manager.persist_pending()
        for task_id, task in list(self.queue_manager.tasks.items()):
            if task.status in RUNNING_STATUSES:
                self.queue_manager.cancel(task_id)

        event.ignore()
        QTimer.singleShot(100, self._finish_close_when_idle)
        logger.info("开始安全退出：已取消运行中的任务")

    def _finish_close_when_idle(self) -> None:
        if self._resources_closed:
            return

        if self.download_page.is_parsing() or self.queue_manager.has_active_workers():
            self._close_attempts += 1
            if self._close_attempts >= 40:  # ~6s without progress: offer an escape hatch
                self._close_attempts = 0
                self.setEnabled(True)
                answer = QMessageBox.warning(
                    None,
                    "仍有任务未结束",
                    "部分后台任务长时间未结束（可能在等待网络响应或 FFmpeg）。\n\n"
                    "强制退出可能留下未完成的临时文件，但不会损坏历史记录。是否强制退出？",
                    QMessageBox.StandardButton.Yes | QMessageBox.StandardButton.No,
                    QMessageBox.StandardButton.No,
                )
                if answer == QMessageBox.StandardButton.Yes:
                    logger.warning("强制退出：后台任务未正常结束")
                    self._close_resources()
                    self.close()
                    return
                self.setEnabled(False)
            QTimer.singleShot(150, self._finish_close_when_idle)
            return

        self._close_resources()
        self.close()

    def _close_resources(self) -> None:
        if self._resources_closed:
            return
        self._resources_closed = True
        self.queue_manager.shutdown()
        self.database.close()
        if self.tray_icon:
            self.tray_icon.hide()
        logger.info("资源已关闭，程序退出")


__all__ = ["MainWindow"]

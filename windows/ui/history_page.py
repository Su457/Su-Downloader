from __future__ import annotations

from pathlib import Path
from typing import Any

from PySide6.QtCore import Qt, QTimer, QUrl, Signal, Slot
from PySide6.QtGui import QDesktopServices
from PySide6.QtWidgets import (
    QAbstractItemView,
    QHeaderView,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QMessageBox,
    QPushButton,
    QTableWidget,
    QTableWidgetItem,
    QVBoxLayout,
    QWidget,
)

from core.formatter import human_bytes
from database.database import HistoryDatabase
from ui.components import GlassCard
from ui.styles import STATUS_LABELS


class HistoryPage(QWidget):
    """Browse and manage persisted download history."""

    redownload_requested = Signal(dict)

    def __init__(
        self, database: HistoryDatabase, parent: QWidget | None = None
    ) -> None:
        super().__init__(parent)
        self.database = database
        self._records: dict[int, dict[str, Any]] = {}
        self._search_timer = QTimer(self)
        self._search_timer.setInterval(180)
        self._search_timer.setSingleShot(True)
        self._search_timer.timeout.connect(self.refresh)
        self._build_ui()
        self.refresh()

    def _build_ui(self) -> None:
        outer = QVBoxLayout(self)
        outer.setContentsMargins(28, 24, 28, 24)
        outer.setSpacing(17)

        title = QLabel("历史记录")
        title.setObjectName("PageTitle")
        outer.addWidget(title)

        subtitle = QLabel("查找过去的下载，快速打开保存位置或重新创建任务。")
        subtitle.setObjectName("PageSubtitle")
        outer.addWidget(subtitle)

        search_card = GlassCard()
        search_layout = QHBoxLayout(search_card)
        search_layout.setContentsMargins(18, 15, 18, 15)
        search_layout.setSpacing(10)

        self.search_input = QLineEdit()
        self.search_input.setPlaceholderText("搜索标题、链接或保存路径")
        self.search_input.setClearButtonEnabled(True)
        self.search_input.textChanged.connect(self._queue_search)
        self.search_input.returnPressed.connect(self._refresh_now)
        search_layout.addWidget(self.search_input, 1)

        self.refresh_button = QPushButton("刷新")
        self.refresh_button.clicked.connect(self._refresh_now)
        search_layout.addWidget(self.refresh_button)
        outer.addWidget(search_card)

        table_card = GlassCard()
        table_card.setObjectName("HistoryTableCard")
        table_layout = QVBoxLayout(table_card)
        table_layout.setContentsMargins(0, 0, 0, 0)
        table_layout.setSpacing(0)

        table_header_widget = QWidget()
        table_header_widget.setObjectName("HistoryTableHeader")
        table_header = QHBoxLayout(table_header_widget)
        table_header.setContentsMargins(18, 14, 18, 10)
        section_title = QLabel("全部下载")
        section_title.setObjectName("SectionTitle")
        table_header.addWidget(section_title)
        table_header.addStretch()
        self.count_label = QLabel("0 条记录")
        self.count_label.setObjectName("Muted")
        table_header.addWidget(self.count_label)
        table_layout.addWidget(table_header_widget)

        self.table = QTableWidget(0, 7)
        self.table.setObjectName("HistoryTable")
        self.table.setHorizontalHeaderLabels(
            ["标题", "来源", "状态", "大小", "下载时间", "保存位置", "操作"]
        )
        self.table.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        self.table.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        self.table.setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
        self.table.setAlternatingRowColors(False)
        self.table.setShowGrid(False)
        self.table.verticalHeader().setVisible(False)
        self.table.verticalHeader().setDefaultSectionSize(60)
        self.table.setWordWrap(False)

        header = self.table.horizontalHeader()
        header.setObjectName("HistoryTableHeaderView")
        header.setHighlightSections(False)
        header.setSectionResizeMode(0, QHeaderView.ResizeMode.Stretch)
        header.setSectionResizeMode(1, QHeaderView.ResizeMode.ResizeToContents)
        header.setSectionResizeMode(2, QHeaderView.ResizeMode.ResizeToContents)
        header.setSectionResizeMode(3, QHeaderView.ResizeMode.ResizeToContents)
        header.setSectionResizeMode(4, QHeaderView.ResizeMode.ResizeToContents)
        header.setSectionResizeMode(5, QHeaderView.ResizeMode.Stretch)
        header.setSectionResizeMode(6, QHeaderView.ResizeMode.Fixed)
        self.table.setColumnWidth(6, 304)
        self.table.cellDoubleClicked.connect(self._open_from_row)
        table_layout.addWidget(self.table, 1)

        self.empty_label = QLabel("还没有下载记录")
        self.empty_label.setObjectName("Muted")
        self.empty_label.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.empty_label.setMinimumHeight(110)
        table_layout.addWidget(self.empty_label)
        outer.addWidget(table_card, 1)

    @Slot(str)
    def _queue_search(self, _text: str) -> None:
        self._search_timer.start()

    @Slot()
    def _refresh_now(self) -> None:
        self._search_timer.stop()
        self.refresh()

    @Slot()
    def refresh(self) -> None:
        records = self.database.search(self.search_input.text())
        self._records = {
            int(record["id"]): record for record in records if record.get("id") is not None
        }

        self.table.setUpdatesEnabled(False)
        self.table.setRowCount(0)
        try:
            for record in records:
                self._append_record(record)
        finally:
            self.table.setUpdatesEnabled(True)

        count = len(records)
        self.count_label.setText(f"{count} 条记录")
        self.table.setVisible(bool(records))
        if records:
            self.empty_label.hide()
        else:
            message = "没有匹配的历史记录" if self.search_input.text().strip() else "还没有下载记录"
            self.empty_label.setText(message)
            self.empty_label.show()

    def _append_record(self, record: dict[str, Any]) -> None:
        row = self.table.rowCount()
        self.table.insertRow(row)
        record_id = int(record["id"])

        title_item = self._text_item(record.get("title") or "未命名")
        title_item.setData(Qt.ItemDataRole.UserRole, record_id)
        title_item.setToolTip(record.get("url") or "")
        self.table.setItem(row, 0, title_item)
        self.table.setItem(row, 1, self._text_item(record.get("site") or "Other"))

        status = str(record.get("status") or "unknown")
        self.table.setItem(row, 2, self._text_item(STATUS_LABELS.get(status, status)))

        size_item = self._text_item(human_bytes(record.get("file_size") or 0))
        size_item.setTextAlignment(
            Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignVCenter
        )
        self.table.setItem(row, 3, size_item)
        self.table.setItem(
            row, 4, self._text_item(self._display_time(record.get("download_time")))
        )

        save_path = str(record.get("save_path") or "")
        path_item = self._text_item(save_path or "--")
        path_item.setToolTip(save_path)
        self.table.setItem(row, 5, path_item)
        self.table.setCellWidget(row, 6, self._action_widget(record_id))

    @staticmethod
    def _text_item(value: object) -> QTableWidgetItem:
        item = QTableWidgetItem(str(value))
        item.setTextAlignment(Qt.AlignmentFlag.AlignLeft | Qt.AlignmentFlag.AlignVCenter)
        return item

    @staticmethod
    def _display_time(value: object) -> str:
        text = str(value or "")
        return text.replace("T", " ")[:19] if text else "--"

    def _action_widget(self, record_id: int) -> QWidget:
        widget = QWidget()
        widget.setObjectName("TableActions")
        layout = QHBoxLayout(widget)
        layout.setContentsMargins(7, 8, 7, 8)
        layout.setSpacing(7)

        open_button = QPushButton("打开位置")
        open_button.setObjectName("TableActionButton")
        open_button.setFixedSize(88, 36)
        open_button.setToolTip("打开文件所在文件夹")
        open_button.clicked.connect(
            lambda _checked=False, current_id=record_id: self._open_record(current_id)
        )
        layout.addWidget(open_button)

        redownload_button = QPushButton("重新下载")
        redownload_button.setObjectName("TableActionButton")
        redownload_button.setFixedSize(88, 36)
        redownload_button.setToolTip("用相同设置创建新的下载任务")
        redownload_button.clicked.connect(
            lambda _checked=False, current_id=record_id: self._redownload(current_id)
        )
        layout.addWidget(redownload_button)

        delete_button = QPushButton("删除")
        delete_button.setObjectName("DangerButton")
        delete_button.setProperty("tableAction", True)
        delete_button.setFixedSize(72, 36)
        delete_button.setToolTip("只删除历史记录，不删除已下载文件")
        delete_button.clicked.connect(
            lambda _checked=False, current_id=record_id: self._delete_record(current_id)
        )
        layout.addWidget(delete_button)
        return widget

    @Slot(int, int)
    def _open_from_row(self, row: int, _column: int) -> None:
        item = self.table.item(row, 0)
        if item is not None:
            record_id = item.data(Qt.ItemDataRole.UserRole)
            if record_id is not None:
                self._open_record(int(record_id))

    def _record(self, record_id: int) -> dict[str, Any] | None:
        record = self._records.get(record_id)
        if record is None:
            record = self.database.get(record_id)
        return record

    def _open_record(self, record_id: int) -> None:
        record = self._record(record_id)
        if not record:
            self.refresh()
            return

        raw_path = str(record.get("save_path") or "").strip()
        if not raw_path:
            QMessageBox.information(self, "无法打开", "这条记录没有保存路径。")
            return

        path = Path(raw_path).expanduser()
        if path.is_file():
            directory = path.parent
        elif path.is_dir():
            directory = path
        else:
            directory = path.parent if path.suffix else path

        if not directory.is_dir():
            QMessageBox.warning(self, "路径不存在", f"找不到保存位置：\n{directory}")
            return

        if not QDesktopServices.openUrl(QUrl.fromLocalFile(str(directory.resolve()))):
            QMessageBox.warning(self, "无法打开", f"系统无法打开：\n{directory}")

    def _redownload(self, record_id: int) -> None:
        record = self._record(record_id)
        if not record:
            QMessageBox.information(self, "记录不存在", "这条历史记录已被删除。")
            self.refresh()
            return
        if not str(record.get("url") or "").strip():
            QMessageBox.warning(self, "无法重新下载", "这条记录没有可用的下载链接。")
            return
        self.redownload_requested.emit(dict(record))

    def _delete_record(self, record_id: int) -> None:
        record = self._record(record_id)
        if not record:
            self.refresh()
            return

        answer = QMessageBox.question(
            self,
            "删除历史记录",
            f"确定删除“{record.get('title') or '未命名'}”的历史记录吗？\n\n"
            "已下载的文件不会被删除。",
            QMessageBox.StandardButton.Yes | QMessageBox.StandardButton.No,
            QMessageBox.StandardButton.No,
        )
        if answer != QMessageBox.StandardButton.Yes:
            return
        self.database.delete(record_id)
        self.refresh()

    def showEvent(self, event) -> None:  # noqa: N802 - Qt API name
        super().showEvent(event)
        self.refresh()

from __future__ import annotations

from PySide6.QtCore import QEasingCurve, QPropertyAnimation, QRectF, QSize, Qt, Signal
from PySide6.QtGui import QColor, QPaintEvent, QPainter, QPalette, QPen
from PySide6.QtWidgets import (
    QAbstractItemView,
    QComboBox,
    QFrame,
    QGraphicsDropShadowEffect,
    QHBoxLayout,
    QLabel,
    QListView,
    QProgressBar,
    QPushButton,
    QSizePolicy,
    QSpinBox,
    QStyle,
    QStyleOptionSpinBox,
    QStyledItemDelegate,
    QStyleOptionViewItem,
    QVBoxLayout,
)

from core.formatter import human_bytes, human_duration, human_speed
from core.models import ACTIVE_STATUSES
from ui.styles import STATUS_LABELS
from ui.theme import suppress_windows_popup_frame


def task_detail_text(task: dict) -> str:
    status = str(task.get("status") or "queued")
    progress = float(task.get("progress") or 0)
    downloaded = human_bytes(task.get("downloaded_bytes"))
    total = human_bytes(task.get("total_bytes"))
    speed = human_speed(task.get("speed"))
    eta = human_duration(task.get("eta")) if task.get("eta") is not None else "--:--"
    gallery = task.get("download_type") == "gallery"
    count = int(task.get("image_count") or 0)

    if status == "queued":
        return "等待空闲下载槽位"
    if status == "starting":
        return "正在准备下载…"
    if status == "processing":
        return "下载完成，正在合并音视频或转换格式…"
    if status == "completed":
        if gallery and count:
            return f"下载完成 · {count} 张图片 · 共 {human_bytes(task.get('total_bytes'))}"
        return f"下载完成 · 文件大小 {human_bytes(task.get('total_bytes'))}"
    if status == "cancelled":
        return f"任务已取消 · 已下载 {downloaded}"
    if status == "cancelling":
        return "正在停止并释放文件…"
    if status == "paused":
        if gallery and count:
            done = min(count, round(progress * count / 100))
            return f"已暂停 · {done} / {count} 张 · {progress:.1f}%"
        return f"已暂停 · {downloaded} / {total} · {progress:.1f}%"
    if status == "failed":
        return str(task.get("error") or "下载失败")
    if gallery and count:
        done = min(count, round(progress * count / 100))
        return f"{progress:.1f}%   已下载 {done} / {count} 张   {speed}"
    return f"{progress:.1f}%   {downloaded} / {total}   {speed}   剩余 {eta}"


class GlassComboItemDelegate(QStyledItemDelegate):
    """Draw combo-box choices as inset rounded rows instead of native bars."""

    def paint(self, painter: QPainter, option: QStyleOptionViewItem, index) -> None:
        styled = QStyleOptionViewItem(option)
        self.initStyleOption(styled, index)
        selected = bool(styled.state & QStyle.StateFlag.State_Selected)
        hovered = bool(styled.state & QStyle.StateFlag.State_MouseOver)
        popup_view = self.parent()
        if isinstance(popup_view, GlassComboPopupView):
            hovered = hovered or popup_view.is_index_hovered(index)

        painter.save()
        painter.setRenderHint(QPainter.RenderHint.Antialiasing, True)
        if selected or hovered:
            if selected:
                background = styled.palette.color(QPalette.ColorRole.Highlight)
            else:
                background = styled.palette.color(QPalette.ColorRole.Text)
                background.setAlpha(18)
            painter.setPen(Qt.PenStyle.NoPen)
            painter.setBrush(background)
            painter.drawRoundedRect(styled.rect.adjusted(8, 4, -8, -4), 9, 9)

        styled.state &= ~(
            QStyle.StateFlag.State_Selected | QStyle.StateFlag.State_MouseOver
        )
        if selected:
            selected_text = styled.palette.color(QPalette.ColorRole.HighlightedText)
            styled.palette.setColor(QPalette.ColorRole.Text, selected_text)
            styled.palette.setColor(QPalette.ColorRole.WindowText, selected_text)
        super().paint(painter, styled, index)
        painter.restore()

    def sizeHint(self, option: QStyleOptionViewItem, index) -> QSize:  # noqa: N802
        size = super().sizeHint(option, index)
        size.setHeight(max(size.height(), 34))
        return size


class GlassComboPopupView(QListView):
    """Transparent popup viewport with a single custom rounded glass surface."""

    RADIUS = 11.0

    def __init__(self, parent=None) -> None:
        super().__init__(parent)
        self.setObjectName("GlassComboPopupView")
        self.setFrameShape(QFrame.Shape.NoFrame)
        self.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        self.setVerticalScrollMode(QAbstractItemView.ScrollMode.ScrollPerPixel)
        self.setMouseTracking(True)
        self.viewport().setMouseTracking(True)
        self._hovered_row = -1
        self._make_widget_transparent(self)
        self._make_widget_transparent(self.viewport())

    @staticmethod
    def _make_widget_transparent(widget) -> None:
        widget.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground, True)
        widget.setAttribute(Qt.WidgetAttribute.WA_NoSystemBackground, True)
        widget.setAutoFillBackground(False)
        palette = widget.palette()
        palette.setColor(QPalette.ColorRole.Window, QColor(0, 0, 0, 0))
        palette.setColor(QPalette.ColorRole.Base, QColor(0, 0, 0, 0))
        widget.setPalette(palette)

    def paintEvent(self, event: QPaintEvent) -> None:  # noqa: N802 - Qt API
        painter = QPainter(self.viewport())
        painter.setRenderHint(QPainter.RenderHint.Antialiasing, True)
        dark = self.palette().color(QPalette.ColorRole.Text).lightness() > 160
        surface = QColor(44, 44, 46, 246) if dark else QColor(255, 255, 255, 246)
        border = QColor(255, 255, 255, 46) if dark else QColor(60, 60, 67, 38)
        rect = QRectF(self.viewport().rect()).adjusted(0.5, 0.5, -0.5, -0.5)
        painter.setPen(QPen(border, 1.0))
        painter.setBrush(surface)
        painter.drawRoundedRect(rect, self.RADIUS, self.RADIUS)
        painter.end()
        super().paintEvent(event)

    def mouseMoveEvent(self, event) -> None:  # noqa: N802 - Qt API
        hovered = self.indexAt(event.position().toPoint())
        hovered_row = hovered.row() if hovered.isValid() else -1
        if hovered_row != self._hovered_row:
            self._hovered_row = hovered_row
            self.viewport().update()
        super().mouseMoveEvent(event)

    def leaveEvent(self, event) -> None:  # noqa: N802 - Qt API
        if self._hovered_row != -1:
            self._hovered_row = -1
            self.viewport().update()
        super().leaveEvent(event)

    def is_index_hovered(self, index) -> bool:
        return index.isValid() and index.row() == self._hovered_row


class GlassComboBox(QComboBox):
    """Combo box whose popup keeps the same glass visual language."""

    def __init__(self, parent=None) -> None:
        super().__init__(parent)
        self._popup_view = GlassComboPopupView(self)
        self.setView(self._popup_view)
        self._glass_delegate = GlassComboItemDelegate(self._popup_view)
        self.view().setItemDelegate(self._glass_delegate)
        self._prepare_popup_container()

    def showPopup(self) -> None:  # noqa: N802 - Qt API
        super().showPopup()
        # Qt creates a private rectangular shadow container around combo
        # popups. Its opaque corners show through our rounded glass view.
        self._prepare_popup_container()
        self._remove_popup_shadow_margins()

    def wheelEvent(self, event) -> None:  # noqa: N802 - Qt API
        # Prevent accidental option changes while the surrounding page scrolls.
        # Ignoring the event lets the parent QScrollArea consume it instead.
        event.ignore()

    def hidePopup(self) -> None:  # noqa: N802 - Qt API
        try:
            layout = self.view().window().layout()
            if layout is not None:
                layout.setEnabled(True)
        except RuntimeError:
            # Qt can destroy the private popup before Python finalizers run.
            pass
        super().hidePopup()

    def _prepare_popup_container(self) -> None:
        popup = self.view().window()
        if popup is self.view():
            return
        popup.setObjectName("GlassComboPopup")
        popup.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground, True)
        popup.setAttribute(Qt.WidgetAttribute.WA_NoSystemBackground, True)
        popup.setAutoFillBackground(False)
        popup.setGraphicsEffect(None)
        current_flags = popup.windowFlags()
        required_flags = (
            Qt.WindowType.FramelessWindowHint
            | Qt.WindowType.NoDropShadowWindowHint
        )
        if current_flags & required_flags != required_flags:
            # Preserve every existing flag (especially Qt.Popup) and add only
            # the hints required for a truly translucent Windows popup.
            popup.setWindowFlags(current_flags | required_flags)
        if isinstance(popup, QFrame):
            popup.setFrameShape(QFrame.Shape.NoFrame)
            popup.setLineWidth(0)
        palette = popup.palette()
        palette.setColor(QPalette.ColorRole.Window, QColor(0, 0, 0, 0))
        palette.setColor(QPalette.ColorRole.Base, QColor(0, 0, 0, 0))
        popup.setPalette(palette)
        suppress_windows_popup_frame(popup)

    def _remove_popup_shadow_margins(self) -> None:
        """Collapse Qt's reserved top/bottom shadow buffer after popup layout."""

        view = self.view()
        popup = view.window()
        layout = popup.layout()
        if layout is None:
            return

        surface_position = view.mapToGlobal(view.rect().topLeft())
        surface_size = view.size()
        for index in range(layout.count()):
            widget = layout.itemAt(index).widget()
            if widget is not None and widget is not view:
                widget.hide()
        layout.setEnabled(False)
        popup.setGeometry(
            surface_position.x(),
            surface_position.y(),
            surface_size.width(),
            surface_size.height(),
        )
        view.setGeometry(popup.rect())


class GlassSpinBox(QSpinBox):
    """Spin box with theme-aware chevrons instead of native Windows arrows."""

    def wheelEvent(self, event) -> None:  # noqa: N802 - Qt API
        # Values should change only through the stepper buttons or keyboard.
        event.ignore()

    def paintEvent(self, event: QPaintEvent) -> None:  # noqa: N802 - Qt API
        super().paintEvent(event)
        option = QStyleOptionSpinBox()
        self.initStyleOption(option)
        painter = QPainter(self)
        painter.setRenderHint(QPainter.RenderHint.Antialiasing, True)
        color = self.palette().color(QPalette.ColorRole.Text)
        color.setAlpha(150 if self.isEnabled() else 70)
        painter.setPen(QPen(color, 1.4, Qt.PenStyle.SolidLine, Qt.PenCapStyle.RoundCap))

        for control, points_up in (
            (QStyle.SubControl.SC_SpinBoxUp, True),
            (QStyle.SubControl.SC_SpinBoxDown, False),
        ):
            rect = self.style().subControlRect(
                QStyle.ComplexControl.CC_SpinBox, option, control, self
            )
            center = rect.center()
            tip_offset = -2 if points_up else 2
            painter.drawLine(center.x() - 3, center.y(), center.x(), center.y() + tip_offset)
            painter.drawLine(center.x(), center.y() + tip_offset, center.x() + 3, center.y())
        painter.end()

class GlassCard(QFrame):
    def __init__(self, parent=None) -> None:
        super().__init__(parent)
        self.setObjectName("GlassCard")
        shadow = QGraphicsDropShadowEffect(self)
        shadow.setBlurRadius(28)
        shadow.setColor(QColor(0, 0, 0, 52))
        shadow.setOffset(0, 6)
        self.setGraphicsEffect(shadow)


class TaskCard(GlassCard):
    action_requested = Signal(str, str)

    def __init__(self, task: dict, parent=None) -> None:
        super().__init__(parent)
        self.task_id = task["task_id"]
        self.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Fixed)
        layout = QVBoxLayout(self)
        layout.setContentsMargins(17, 14, 17, 14)
        layout.setSpacing(10)

        top = QHBoxLayout()
        self.title_label = QLabel(task.get("title", "未命名任务"))
        self.title_label.setObjectName("SectionTitle")
        self.title_label.setWordWrap(True)
        self.title_label.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        self.title_label.setToolTip(task.get("title", "未命名任务"))
        top.addWidget(self.title_label, 1)
        self.status_label = QLabel()
        self.status_label.setObjectName("Muted")
        top.addWidget(self.status_label)
        layout.addLayout(top)

        self.progress_bar = QProgressBar()
        self.progress_bar.setRange(0, 1000)
        self._bar_busy = False
        self._progress_animation = QPropertyAnimation(self.progress_bar, b"value", self)
        self._progress_animation.setDuration(120)
        self._progress_animation.setEasingCurve(QEasingCurve.Type.OutCubic)
        layout.addWidget(self.progress_bar)

        bottom = QHBoxLayout()
        self.detail_label = QLabel()
        self.detail_label.setObjectName("Muted")
        self.detail_label.setWordWrap(True)
        self.detail_label.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        self.detail_label.setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Preferred)
        bottom.addWidget(self.detail_label, 1)
        self.pause_button = QPushButton("暂停")
        self.pause_button.setObjectName("TaskActionButton")
        self.pause_button.setFixedSize(84, 38)
        self.pause_button.clicked.connect(self._pause_or_resume)
        bottom.addWidget(self.pause_button)
        self.cancel_button = QPushButton("取消")
        self.cancel_button.setObjectName("TaskActionButton")
        self.cancel_button.setFixedSize(84, 38)
        self.cancel_button.clicked.connect(lambda: self.action_requested.emit(self.task_id, "cancel"))
        bottom.addWidget(self.cancel_button)
        self.retry_button = QPushButton("重新下载")
        self.retry_button.setObjectName("TaskPrimaryButton")
        self.retry_button.setFixedSize(104, 38)
        self.retry_button.clicked.connect(lambda: self.action_requested.emit(self.task_id, "retry"))
        bottom.addWidget(self.retry_button)
        self.open_button = QPushButton("打开位置")
        self.open_button.setObjectName("TaskActionButton")
        self.open_button.setFixedSize(104, 38)
        self.open_button.clicked.connect(lambda: self.action_requested.emit(self.task_id, "open"))
        bottom.addWidget(self.open_button)
        self.delete_button = QPushButton("删除")
        self.delete_button.setObjectName("DangerButton")
        self.delete_button.setFixedSize(76, 38)
        self.delete_button.clicked.connect(lambda: self.action_requested.emit(self.task_id, "delete"))
        bottom.addWidget(self.delete_button)
        layout.addLayout(bottom)
        self._status = "queued"
        self.update_task(task)

    def _pause_or_resume(self) -> None:
        action = "resume" if self._status == "paused" else "pause"
        self.action_requested.emit(self.task_id, action)

    def update_task(self, task: dict) -> None:
        self._status = task.get("status", "queued")
        title = task.get("title", "未命名任务")
        self.title_label.setText(title)
        self.title_label.setToolTip(title)
        self.status_label.setText(STATUS_LABELS.get(self._status, self._status))
        self._set_style_property(self.status_label, "taskStatus", self._status)
        progress = float(task.get("progress") or 0)
        busy = self._status == "processing"
        if busy != self._bar_busy:
            self._bar_busy = busy
            self._progress_animation.stop()
            self.progress_bar.setRange(0, 0 if busy else 1000)
        if not busy:
            target_progress = max(0, min(1000, int(progress * 10)))
            if self._status == "queued" and target_progress == 0:
                self.progress_bar.setValue(0)
            elif target_progress != self.progress_bar.value():
                self._progress_animation.setStartValue(self.progress_bar.value())
                self._progress_animation.setEndValue(target_progress)
                self._progress_animation.start()

        detail = task_detail_text(task)
        if self._status == "failed":
            self._set_style_property(self.detail_label, "taskError", True)
            self.detail_label.setToolTip(detail)
            self.detail_label.setText(detail)
        else:
            self._set_style_property(self.detail_label, "taskError", False)
            self.detail_label.setToolTip("")
            self.detail_label.setText(detail)

        active = self._status in ACTIVE_STATUSES
        self.pause_button.setVisible(active and self._status != "processing")
        self.pause_button.setText("继续" if self._status == "paused" else "暂停")
        self.cancel_button.setVisible(active or self._status == "queued")
        self.retry_button.setVisible(self._status in {"failed", "cancelled", "completed"})
        self.open_button.setVisible(self._status == "completed" and bool(task.get("result_path")))
        self.delete_button.setVisible(self._status in {"failed", "cancelled", "completed"})

    @staticmethod
    def _set_style_property(widget, name: str, value: object) -> None:
        if widget.property(name) == value:
            return
        widget.setProperty(name, value)
        widget.style().unpolish(widget)
        widget.style().polish(widget)
        widget.update()

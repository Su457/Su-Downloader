from __future__ import annotations

from PySide6.QtCore import QEasingCurve, QPropertyAnimation, Qt, Signal
from PySide6.QtGui import QColor
from PySide6.QtWidgets import (
    QFrame,
    QGraphicsDropShadowEffect,
    QHBoxLayout,
    QLabel,
    QProgressBar,
    QPushButton,
    QSizePolicy,
    QVBoxLayout,
)

from core.formatter import human_bytes, human_duration, human_speed
from core.models import ACTIVE_STATUSES
from ui.styles import STATUS_LABELS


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

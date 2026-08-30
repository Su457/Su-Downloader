from __future__ import annotations

from string import Template

from PySide6.QtGui import QColor, QPalette


def theme_tokens(dark: bool) -> dict[str, str]:
    if dark:
        return {
            "text": "#F5F5F7",
            "secondary": "#A1A1A6",
            "tertiary": "#74747A",
            "window": "#0D0D0F",
            "root": "rgba(18, 18, 20, 218)",
            "sidebar": "rgba(28, 28, 30, 196)",
            "card": "rgba(44, 44, 46, 188)",
            "card_border": "rgba(255, 255, 255, 34)",
            "field": "rgba(18, 18, 20, 168)",
            "field_border": "rgba(255, 255, 255, 40)",
            "field_disabled": "rgba(44, 44, 46, 108)",
            "button": "rgba(255, 255, 255, 18)",
            "button_hover": "rgba(255, 255, 255, 30)",
            "button_pressed": "rgba(255, 255, 255, 12)",
            "separator": "rgba(255, 255, 255, 27)",
            "nav_checked": "rgba(10, 132, 255, 48)",
            "nav_border": "rgba(64, 156, 255, 100)",
            "segment": "rgba(118, 118, 128, 48)",
            "segment_checked": "rgba(99, 99, 102, 205)",
            "table_header": "rgba(28, 28, 30, 178)",
            "scrollbar": "rgba(255, 255, 255, 52)",
            "tooltip": "#2C2C2E",
            "tooltip_border": "#48484A",
            "accent": "#0A84FF",
            "accent_hover": "#409CFF",
            "accent_pressed": "#0060DF",
            "accent_soft": "rgba(10, 132, 255, 54)",
            "selection": "rgba(10, 132, 255, 104)",
            "danger": "#FF453A",
            "success": "#30D158",
            "warning": "#FF9F0A",
            "processing": "#64D2FF",
            "highlight_text": "#FFFFFF",
        }
    return {
        "text": "#1D1D1F",
        "secondary": "#6E6E73",
        "tertiary": "#8E8E93",
        "window": "#F2F2F7",
        "root": "rgba(246, 246, 248, 210)",
        "sidebar": "rgba(255, 255, 255, 178)",
        "card": "rgba(255, 255, 255, 196)",
        "card_border": "rgba(255, 255, 255, 235)",
        "field": "rgba(255, 255, 255, 188)",
        "field_border": "rgba(60, 60, 67, 38)",
        "field_disabled": "rgba(229, 229, 234, 164)",
        "button": "rgba(255, 255, 255, 154)",
        "button_hover": "rgba(255, 255, 255, 222)",
        "button_pressed": "rgba(229, 229, 234, 204)",
        "separator": "rgba(60, 60, 67, 30)",
        "nav_checked": "rgba(0, 122, 255, 27)",
        "nav_border": "rgba(0, 122, 255, 72)",
        "segment": "rgba(118, 118, 128, 30)",
        "segment_checked": "rgba(255, 255, 255, 242)",
        "table_header": "rgba(242, 242, 247, 210)",
        "scrollbar": "rgba(60, 60, 67, 62)",
        "tooltip": "#FFFFFF",
        "tooltip_border": "#D1D1D6",
        "accent": "#007AFF",
        "accent_hover": "#0A6FDB",
        "accent_pressed": "#0057D9",
        "accent_soft": "rgba(0, 122, 255, 30)",
        "selection": "rgba(0, 122, 255, 72)",
        "danger": "#D70015",
        "success": "#248A3D",
        "warning": "#C93400",
        "processing": "#0071A4",
        "highlight_text": "#FFFFFF",
    }


_STYLE = Template(
    r"""
* {
    font-family: "Segoe UI Variable Text", "Segoe UI", "Microsoft YaHei UI", sans-serif;
    font-size: 14px;
    color: $text;
}
QMainWindow { background: $window; }
QMainWindow[nativeMaterial="true"] { background: transparent; }
QWidget#AppRoot { background: $root; }
QStackedWidget, QStackedWidget > QWidget { background: transparent; }
QWidget#Sidebar {
    background: $sidebar;
    border-right: 1px solid $separator;
}
QLabel#Brand { font-size: 19px; font-weight: 700; color: $text; }
QLabel#BrandMark {
    font-size: 22px;
    font-weight: 800;
    color: #FFFFFF;
    background: qlineargradient(x1:0, y1:0, x2:1, y2:1,
        stop:0 #5AC8FA, stop:1 $accent);
    border: 1px solid rgba(255, 255, 255, 92);
    border-radius: 15px;
    min-width: 42px;
    max-width: 42px;
    min-height: 42px;
    max-height: 42px;
}
QPushButton#NavButton {
    text-align: left;
    padding: 12px 16px;
    border: 1px solid transparent;
    border-radius: 13px;
    color: $secondary;
    background: transparent;
    font-weight: 600;
}
QPushButton#NavButton:hover { background: $button; color: $text; }
QPushButton#NavButton:pressed { background: $button_pressed; }
QPushButton#NavButton:checked {
    color: $accent;
    background: $nav_checked;
    border: 1px solid $nav_border;
}
QLabel#PageTitle { font-size: 30px; font-weight: 700; color: $text; }
QLabel#PageSubtitle { font-size: 13px; color: $secondary; }
QLabel#SectionTitle { font-size: 17px; font-weight: 700; color: $text; }
QLabel#Muted, QLabel#MetaLabel { color: $secondary; font-size: 12px; }
QLabel#InfoTitle { font-size: 19px; font-weight: 700; color: $text; }
QLabel#ThumbnailPlaceholder {
    background: $field;
    border: 1px solid $separator;
    border-radius: 14px;
    color: $tertiary;
}
QWidget#GlassCard, QFrame#GlassCard {
    background: $card;
    border: 1px solid $card_border;
    border-radius: 20px;
}
QLineEdit, QComboBox, QSpinBox, QPlainTextEdit {
    background: $field;
    border: 1px solid $field_border;
    border-radius: 11px;
    padding: 9px 11px;
    selection-background-color: $accent;
    selection-color: $highlight_text;
}
QLineEdit:hover, QComboBox:hover, QSpinBox:hover, QPlainTextEdit:hover {
    border-color: $nav_border;
}
QLineEdit:focus, QComboBox:focus, QSpinBox:focus, QPlainTextEdit:focus {
    border: 1px solid $accent;
}
QLineEdit:disabled, QComboBox:disabled, QSpinBox:disabled {
    color: $tertiary;
    background: $field_disabled;
}
QSpinBox { padding-right: 40px; }
QSpinBox::up-button,
QSpinBox::down-button {
    subcontrol-origin: border;
    width: 30px;
    background: $button;
    border: 0;
    border-left: 1px solid $separator;
}
QSpinBox::up-button {
    subcontrol-position: top right;
    border-top-right-radius: 10px;
    border-bottom: 1px solid $separator;
}
QSpinBox::down-button {
    subcontrol-position: bottom right;
    border-bottom-right-radius: 10px;
}
QSpinBox::up-button:hover,
QSpinBox::down-button:hover { background: $button_hover; }
QSpinBox::up-button:pressed,
QSpinBox::down-button:pressed { background: $button_pressed; }
QSpinBox::up-arrow,
QSpinBox::down-arrow { image: none; width: 0; height: 0; }
QComboBox::drop-down { border: 0; width: 28px; }
QFrame#GlassComboPopup, QComboBoxPrivateContainer {
    background: transparent;
    border: 0;
}
QAbstractItemView#GlassComboPopupView {
    background: transparent;
    border: 0;
    outline: 0;
    padding: 0;
}
QAbstractItemView#GlassComboPopupView::item {
    background: transparent;
    min-height: 32px;
    padding: 0 12px;
    border: 0;
}
QAbstractItemView#GlassComboPopupView::item:hover,
QAbstractItemView#GlassComboPopupView::item:selected {
    background: transparent;
    border: 0;
}
QPushButton {
    border: 1px solid $card_border;
    border-radius: 11px;
    padding: 9px 15px;
    background: $button;
    color: $text;
    font-weight: 600;
}
QPushButton:hover { background: $button_hover; border-color: $nav_border; }
QPushButton:pressed { background: $button_pressed; }
QPushButton:disabled { color: $tertiary; border-color: $separator; }
QPushButton#PrimaryButton {
    color: #FFFFFF;
    border: 1px solid rgba(255, 255, 255, 72);
    border-radius: 12px;
    background: qlineargradient(x1:0, y1:0, x2:1, y2:0,
        stop:0 #37A6FF, stop:1 $accent);
    padding: 11px 19px;
}
QPushButton#PrimaryButton:hover { background: $accent_hover; }
QPushButton#PrimaryButton:pressed { background: $accent_pressed; }
QPushButton#PasteButton {
    color: $accent;
    border-color: $nav_border;
    background: $accent_soft;
    padding: 11px 17px;
}
QPushButton#PasteButton:hover { background: $button_hover; }
QPushButton#PasteButton:pressed { background: $button_pressed; }
QPushButton#DangerButton { color: $danger; }
QWidget#SegmentedControl {
    background: $segment;
    border: 1px solid $separator;
    border-radius: 12px;
}
QPushButton#SegmentButton {
    border: 0;
    border-radius: 9px;
    padding: 8px 18px;
    background: transparent;
    color: $secondary;
    font-weight: 600;
}
QPushButton#SegmentButton:hover { background: $button; color: $text; }
QPushButton#SegmentButton:checked {
    background: $segment_checked;
    color: $text;
    border: 1px solid $card_border;
}
QWidget#TableActions { background: transparent; }
QPushButton#TableActionButton,
QPushButton#DangerButton[tableAction="true"],
QPushButton#TaskActionButton,
QPushButton#TaskPrimaryButton {
    padding: 0;
    border-radius: 10px;
    font-size: 13px;
    font-weight: normal;
}
QPushButton#TableActionButton { color: $text; }
QPushButton#TaskPrimaryButton {
    color: $accent;
    border-color: $nav_border;
    background: $accent_soft;
}
QCheckBox { spacing: 8px; color: $text; }
QCheckBox::indicator {
    width: 18px;
    height: 18px;
    border: 1px solid $field_border;
    border-radius: 6px;
    background: $field;
}
QCheckBox::indicator:hover { border-color: $accent; }
QCheckBox::indicator:checked { background: $accent; border-color: $accent; }
QProgressBar {
    border: 0;
    border-radius: 4px;
    height: 8px;
    text-align: center;
    background: $separator;
    color: transparent;
}
QProgressBar::chunk { border-radius: 4px; background: $accent; }
QScrollArea, QScrollArea > QWidget, QScrollArea > QWidget > QWidget {
    border: 0;
    background: transparent;
}
QScrollBar:vertical { background: transparent; width: 10px; margin: 3px; }
QScrollBar::handle:vertical {
    background: $scrollbar;
    border-radius: 4px;
    min-height: 32px;
}
QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical { height: 0; }
QTableWidget {
    background: transparent;
    alternate-background-color: transparent;
    border: 0;
    gridline-color: $separator;
    selection-background-color: $selection;
    outline: 0;
}
QFrame#HistoryTableCard {
    background: $card;
    border: 1px solid $card_border;
    border-radius: 18px;
}
QWidget#HistoryTableHeader { background: transparent; border: 0; }
QHeaderView#HistoryTableHeaderView::section { background: transparent; }
QHeaderView::section {
    background: $table_header;
    color: $secondary;
    border: 0;
    border-bottom: 1px solid $separator;
    padding: 10px;
    font-weight: 600;
}
QTableWidget::item { padding: 8px; border-bottom: 1px solid $separator; }
QToolTip {
    background: $tooltip;
    color: $text;
    border: 1px solid $tooltip_border;
    padding: 7px;
}
QMessageBox, QDialog, QMenu { background: $window; color: $text; }
QMenu { border: 1px solid $separator; padding: 6px; }
QMenu::item { padding: 7px 22px 7px 12px; border-radius: 7px; }
QMenu::item:selected { background: $accent_soft; color: $accent; }
QLabel#Muted[taskStatus="completed"] { color: $success; }
QLabel#Muted[taskStatus="failed"] { color: $danger; }
QLabel#Muted[taskStatus="paused"] { color: $warning; }
QLabel#Muted[taskStatus="processing"] { color: $processing; }
QLabel#Muted[taskStatus="downloading"],
QLabel#Muted[taskStatus="starting"] { color: $accent; }
QLabel#Muted[taskError="true"] { color: $danger; }
"""
)


def build_app_style(dark: bool) -> str:
    return _STYLE.substitute(theme_tokens(dark))


def build_app_palette(dark: bool) -> QPalette:
    colors = theme_tokens(dark)
    palette = QPalette()
    role = QPalette.ColorRole
    palette.setColor(role.Window, QColor(colors["window"]))
    palette.setColor(role.WindowText, QColor(colors["text"]))
    palette.setColor(role.Base, QColor(colors["window"]))
    palette.setColor(role.AlternateBase, QColor("#1C1C1E" if dark else "#FFFFFF"))
    palette.setColor(role.ToolTipBase, QColor(colors["tooltip"]))
    palette.setColor(role.ToolTipText, QColor(colors["text"]))
    palette.setColor(role.Text, QColor(colors["text"]))
    palette.setColor(role.Button, QColor(colors["window"]))
    palette.setColor(role.ButtonText, QColor(colors["text"]))
    palette.setColor(role.BrightText, QColor(colors["danger"]))
    palette.setColor(role.Highlight, QColor(colors["accent"]))
    palette.setColor(role.HighlightedText, QColor(colors["highlight_text"]))
    palette.setColor(role.PlaceholderText, QColor(colors["tertiary"]))
    return palette


# Compatibility for code importing the historical constant.
APP_STYLE = build_app_style(True)


STATUS_LABELS = {
    "queued": "等待中",
    "starting": "准备中",
    "downloading": "下载中",
    "paused": "已暂停",
    "processing": "处理中",
    "cancelling": "正在取消",
    "cancelled": "已取消",
    "completed": "已完成",
    "failed": "失败",
}


__all__ = [
    "APP_STYLE",
    "STATUS_LABELS",
    "build_app_palette",
    "build_app_style",
    "theme_tokens",
]

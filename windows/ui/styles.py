APP_STYLE = r"""
* {
    font-family: "Segoe UI", "Microsoft YaHei UI", sans-serif;
    font-size: 14px;
    color: #eaf0ff;
}
QMainWindow, QWidget#AppRoot {
    background: qlineargradient(x1:0, y1:0, x2:1, y2:1,
        stop:0 #10152a, stop:0.42 #172849, stop:1 #241a3f);
}
QWidget#Sidebar {
    background: rgba(11, 17, 34, 205);
    border-right: 1px solid rgba(255, 255, 255, 24);
}
QLabel#Brand {
    font-size: 22px;
    font-weight: 700;
    color: #ffffff;
}
QLabel#BrandMark {
    font-size: 23px;
    font-weight: 800;
    color: #ffffff;
    background: qlineargradient(x1:0, y1:0, x2:1, y2:1, stop:0 #6d7cff, stop:1 #a35cff);
    border-radius: 16px;
    min-width: 42px;
    max-width: 42px;
    min-height: 42px;
    max-height: 42px;
}
QPushButton#NavButton {
    text-align: left;
    padding: 12px 16px;
    border: 0;
    border-radius: 12px;
    color: #aeb9d5;
    background: transparent;
    font-weight: 600;
}
QPushButton#NavButton:hover { background: rgba(255, 255, 255, 12); color: #ffffff; }
QPushButton#NavButton:checked {
    color: #ffffff;
    background: rgba(104, 119, 255, 42);
    border: 1px solid rgba(129, 142, 255, 70);
}
QLabel#PageTitle { font-size: 28px; font-weight: 750; color: #ffffff; }
QLabel#PageSubtitle { font-size: 13px; color: #9eabc9; }
QLabel#SectionTitle { font-size: 17px; font-weight: 700; color: #f5f7ff; }
QLabel#Muted, QLabel#MetaLabel { color: #9eabc9; font-size: 12px; }
QLabel#InfoTitle { font-size: 19px; font-weight: 700; color: white; }
QWidget#GlassCard, QFrame#GlassCard {
    background: rgba(255, 255, 255, 14);
    border: 1px solid rgba(255, 255, 255, 28);
    border-radius: 18px;
}
QLineEdit, QComboBox, QSpinBox, QPlainTextEdit {
    background: rgba(4, 9, 24, 120);
    border: 1px solid rgba(255, 255, 255, 30);
    border-radius: 10px;
    padding: 9px 11px;
    selection-background-color: #6d7cff;
}
QLineEdit:focus, QComboBox:focus, QSpinBox:focus, QPlainTextEdit:focus {
    border: 1px solid rgba(125, 140, 255, 180);
}
QLineEdit:disabled, QComboBox:disabled { color: #76809a; background: rgba(4, 9, 24, 65); }
QComboBox::drop-down { border: 0; width: 26px; }
QComboBox QAbstractItemView {
    background: #1d2744;
    border: 1px solid #394667;
    selection-background-color: #5969dd;
    outline: 0;
}
QPushButton {
    border: 1px solid rgba(255, 255, 255, 28);
    border-radius: 10px;
    padding: 9px 15px;
    background: rgba(255, 255, 255, 14);
    font-weight: 600;
}
QPushButton:hover { background: rgba(255, 255, 255, 25); }
QPushButton:pressed { background: rgba(255, 255, 255, 10); }
QPushButton:disabled { color: #6f7890; border-color: rgba(255,255,255,12); }
QPushButton#PrimaryButton {
    color: white;
    border: 0;
    background: qlineargradient(x1:0, y1:0, x2:1, y2:0, stop:0 #6878f3, stop:1 #9b5de5);
    padding: 11px 19px;
}
QPushButton#PrimaryButton:hover { background: #7e83f3; }
QPushButton#DangerButton { color: #ff9ea8; }
QWidget#TableActions { background: transparent; }
QPushButton#TableActionButton,
QPushButton#DangerButton[tableAction="true"] {
    padding: 0;
    border-radius: 9px;
    font-size: 13px;
    font-weight: normal;
}
QPushButton#TableActionButton { color: #dce5ff; }
QPushButton#TaskActionButton,
QPushButton#TaskPrimaryButton {
    padding: 0;
    border-radius: 9px;
    font-size: 13px;
    font-weight: normal;
}
QPushButton#TaskPrimaryButton {
    color: #ffffff;
    border-color: rgba(129, 142, 255, 90);
    background: rgba(104, 119, 255, 45);
}
QCheckBox { spacing: 8px; color: #cbd4ea; }
QCheckBox::indicator {
    width: 17px; height: 17px; border: 1px solid #5c6885; border-radius: 5px;
    background: rgba(4, 9, 24, 120);
}
QCheckBox::indicator:checked { background: #7381f4; border-color: #8793ff; }
QProgressBar {
    border: 0; border-radius: 4px; height: 8px; text-align: center;
    background: rgba(255, 255, 255, 16); color: transparent;
}
QProgressBar::chunk {
    border-radius: 4px;
    background: qlineargradient(x1:0, y1:0, x2:1, y2:0, stop:0 #6778ee, stop:1 #a35de1);
}
QScrollArea { border: 0; background: transparent; }
QScrollArea > QWidget > QWidget { background: transparent; }
QScrollBar:vertical { background: transparent; width: 9px; margin: 2px; }
QScrollBar::handle:vertical { background: rgba(255,255,255,45); border-radius: 4px; min-height: 30px; }
QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical { height: 0; }
QTableWidget {
    background: transparent; border: 0; gridline-color: rgba(255,255,255,12);
    selection-background-color: rgba(103,120,238,60); outline: 0;
}
QHeaderView::section {
    background: rgba(7, 13, 29, 100); color: #9eabc9; border: 0;
    border-bottom: 1px solid rgba(255,255,255,22); padding: 10px; font-weight: 600;
}
QTableWidget::item { padding: 8px; border-bottom: 1px solid rgba(255,255,255,12); }
QToolTip { background: #202945; color: white; border: 1px solid #465273; padding: 5px; }
QMessageBox { background: #17213a; }
"""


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

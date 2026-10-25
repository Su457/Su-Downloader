from __future__ import annotations

import sys
from pathlib import Path

from PySide6.QtNetwork import QNetworkProxyFactory
from PySide6.QtGui import QIcon
from PySide6.QtWidgets import QApplication

from core.app_log import setup_logging
from ui.main_window import MainWindow


def _install_excepthook(logger) -> None:
    def _hook(exc_type, exc_value, exc_tb) -> None:
        if issubclass(exc_type, KeyboardInterrupt):
            sys.__excepthook__(exc_type, exc_value, exc_tb)
            return
        logger.error("未捕获的异常", exc_info=(exc_type, exc_value, exc_tb))
        sys.__excepthook__(exc_type, exc_value, exc_tb)

    sys.excepthook = _hook


def main() -> int:
    logger = setup_logging()
    _install_excepthook(logger)
    logger.info("Su Downloader 启动")

    app = QApplication(sys.argv)
    # 让 Qt 网络请求（封面加载）跟随系统代理；应用内的代理配置会覆盖它
    QNetworkProxyFactory.setUseSystemConfiguration(True)
    app.setApplicationName("Su Downloader")
    app.setOrganizationName("Su Downloader")
    app.setWindowIcon(
        QIcon(str(Path(__file__).resolve().parent / "assets" / "su_downloader_icon.ico"))
    )
    app.setStyle("Fusion")

    window = MainWindow()
    window.show()
    return app.exec()


if __name__ == "__main__":
    raise SystemExit(main())

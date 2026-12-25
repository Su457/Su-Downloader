import os

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

import pytest
from PySide6.QtWidgets import QApplication, QLabel

from config.settings import ConfigManager
from ui.settings_page import SettingsPage


@pytest.fixture(scope="module")
def app() -> QApplication:
    instance = QApplication.instance() or QApplication([])
    instance.setStyle("Fusion")
    return instance


def test_settings_page_shows_disclaimer_card(app: QApplication, tmp_path) -> None:
    page = SettingsPage(ConfigManager(tmp_path / "config.json"))
    try:
        texts = [label.text() for label in page.findChildren(QLabel)]
        assert "关于与免责声明" in texts
        assert any("仅用于技术学习与个人合法内容管理" in text for text in texts)
        assert any("绕过 DRM/付费限制" in text for text in texts)
    finally:
        page.close()
        app.processEvents()

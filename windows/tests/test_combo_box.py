import os

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

import pytest
from PySide6.QtCore import QPoint, QPointF, Qt
from PySide6.QtGui import QPalette, QWheelEvent
from PySide6.QtTest import QTest
from PySide6.QtWidgets import QApplication, QFrame, QPushButton, QVBoxLayout, QWidget

from ui.components import GlassComboBox, GlassComboPopupView, GlassSpinBox


@pytest.fixture(scope="module")
def app() -> QApplication:
    instance = QApplication.instance() or QApplication([])
    instance.setStyle("Fusion")
    return instance


@pytest.fixture()
def combo_host(app: QApplication):
    host = QWidget()
    host.resize(320, 180)
    layout = QVBoxLayout(host)
    combo = GlassComboBox()
    combo.addItems(["视频", "视频 + 字幕", "仅音频", "MP3"])
    outside = QPushButton("弹层外部")
    layout.addWidget(combo)
    layout.addStretch()
    layout.addWidget(outside)
    host.show()
    app.processEvents()
    yield host, combo, outside
    combo.hidePopup()
    host.close()
    app.processEvents()


def test_popup_surface_is_transparent_and_preserves_popup_flags(
    app: QApplication, combo_host
) -> None:
    _host, combo, _outside = combo_host
    combo.showPopup()
    app.processEvents()

    view = combo.view()
    popup = view.window()
    assert isinstance(view, GlassComboPopupView)
    assert view.RADIUS == 11.0
    assert popup.windowFlags() & Qt.WindowType.Popup
    assert popup.windowFlags() & Qt.WindowType.FramelessWindowHint
    assert popup.windowFlags() & Qt.WindowType.NoDropShadowWindowHint
    assert popup.testAttribute(Qt.WidgetAttribute.WA_TranslucentBackground)
    assert popup.testAttribute(Qt.WidgetAttribute.WA_NoSystemBackground)
    assert popup.graphicsEffect() is None
    assert isinstance(popup, QFrame)
    assert popup.frameShape() == QFrame.Shape.NoFrame
    assert view.geometry() == popup.rect()
    assert popup.palette().color(QPalette.ColorRole.Window).alpha() == 0
    assert view.palette().color(QPalette.ColorRole.Base).alpha() == 0
    assert view.testAttribute(Qt.WidgetAttribute.WA_TranslucentBackground)
    assert view.testAttribute(Qt.WidgetAttribute.WA_NoSystemBackground)
    assert not view.autoFillBackground()
    assert view.viewport().palette().color(QPalette.ColorRole.Base).alpha() == 0
    assert view.viewport().palette().color(QPalette.ColorRole.Window).alpha() == 0
    assert view.viewport().testAttribute(Qt.WidgetAttribute.WA_TranslucentBackground)
    assert view.viewport().testAttribute(Qt.WidgetAttribute.WA_NoSystemBackground)
    assert not view.viewport().autoFillBackground()

    popup_image = popup.grab().toImage()
    corners = (
        (0, 0),
        (popup_image.width() - 1, 0),
        (0, popup_image.height() - 1),
        (popup_image.width() - 1, popup_image.height() - 1),
    )
    corner_alphas = [popup_image.pixelColor(x, y).alpha() for x, y in corners]
    # The offscreen Qt backend can retain a few alpha levels for rounded-edge
    # antialiasing, but an opaque rectangular corner would be close to 255.
    assert all(alpha <= 24 for alpha in corner_alphas), corner_alphas
    center = popup_image.pixelColor(popup_image.width() // 2, popup_image.height() // 2)
    assert center.alpha() >= 230


def test_keyboard_enter_and_escape_keep_native_combo_behavior(
    app: QApplication, combo_host
) -> None:
    _host, combo, _outside = combo_host
    combo.setCurrentIndex(0)
    combo.showPopup()
    app.processEvents()
    view = combo.view()
    view.setFocus()

    QTest.keyClick(view, Qt.Key.Key_Down)
    QTest.keyClick(view, Qt.Key.Key_Up)
    QTest.keyClick(view, Qt.Key.Key_Down)
    QTest.keyClick(view, Qt.Key.Key_Return)
    app.processEvents()
    assert combo.currentIndex() == 1
    assert not view.window().isVisible()

    combo.showPopup()
    app.processEvents()
    view.setFocus()
    QTest.keyClick(view, Qt.Key.Key_Down)
    QTest.keyClick(view, Qt.Key.Key_Escape)
    app.processEvents()
    assert combo.currentIndex() == 1
    assert not view.window().isVisible()


def test_hover_tracks_the_item_under_the_pointer(
    app: QApplication, combo_host
) -> None:
    _host, combo, _outside = combo_host
    combo.showPopup()
    app.processEvents()
    view = combo.view()
    hovered = combo.model().index(1, combo.modelColumn())

    QTest.mouseMove(view.viewport(), view.visualRect(hovered).center())
    app.processEvents()
    assert view.is_index_hovered(hovered)


def test_clicking_outside_closes_popup(app: QApplication, combo_host) -> None:
    _host, combo, _outside = combo_host
    combo.showPopup()
    app.processEvents()
    popup = combo.view().window()
    assert popup.isVisible()
    assert app.activePopupWidget() is popup

    # A native Qt.Popup receives the grabbed mouse press first; a negative
    # local coordinate represents a click outside its window geometry.
    QTest.mouseClick(popup, Qt.MouseButton.LeftButton, pos=QPoint(-8, -8))
    app.processEvents()
    assert not popup.isVisible()
    assert app.activePopupWidget() is None


def test_wheel_does_not_change_combo_or_spin_value(app: QApplication) -> None:
    def wheel_event() -> QWheelEvent:
        return QWheelEvent(
            QPointF(8, 8),
            QPointF(8, 8),
            QPoint(),
            QPoint(0, 120),
            Qt.MouseButton.NoButton,
            Qt.KeyboardModifier.NoModifier,
            Qt.ScrollPhase.ScrollUpdate,
            False,
        )

    combo = GlassComboBox()
    combo.addItems(["视频", "音频"])
    combo.setCurrentIndex(1)
    combo_event = wheel_event()
    combo.wheelEvent(combo_event)
    assert combo.currentIndex() == 1
    assert not combo_event.isAccepted()

    spin = GlassSpinBox()
    spin.setRange(0, 10)
    spin.setValue(5)
    spin_event = wheel_event()
    spin.wheelEvent(spin_event)
    assert spin.value() == 5
    assert not spin_event.isAccepted()

from __future__ import annotations

import ctypes
import sys

from PySide6.QtCore import Qt
from PySide6.QtGui import QGuiApplication, QPalette
from PySide6.QtWidgets import QWidget


THEME_MODES = {"system", "dark", "light"}


def normalize_theme_mode(value: object) -> str:
    mode = str(value or "system").lower()
    return mode if mode in THEME_MODES else "system"


def system_prefers_dark() -> bool:
    app = QGuiApplication.instance()
    if app is None:
        return False
    scheme = app.styleHints().colorScheme()
    if scheme == Qt.ColorScheme.Dark:
        return True
    if scheme == Qt.ColorScheme.Light:
        return False
    return app.palette().color(QPalette.ColorRole.Window).lightness() < 128


def resolve_dark_theme(mode: object, system_dark: bool | None = None) -> bool:
    normalized = normalize_theme_mode(mode)
    if normalized == "dark":
        return True
    if normalized == "light":
        return False
    return system_prefers_dark() if system_dark is None else system_dark


def _set_dwm_int(hwnd: int, attribute: int, value: int) -> bool:
    try:
        dwmapi = ctypes.WinDLL("dwmapi")
        payload = ctypes.c_int(value)
        result = dwmapi.DwmSetWindowAttribute(
            ctypes.c_void_p(hwnd),
            ctypes.c_uint(attribute),
            ctypes.byref(payload),
            ctypes.sizeof(payload),
        )
        return result == 0
    except (AttributeError, OSError):
        return False


def apply_windows_backdrop(window: QWidget, dark: bool) -> bool:
    """Apply Windows 11 Acrylic and native rounded corners when available."""

    if sys.platform != "win32":
        return False

    hwnd = int(window.winId())
    # 20: DWMWA_USE_IMMERSIVE_DARK_MODE, 33: WINDOW_CORNER_PREFERENCE,
    # 38: SYSTEMBACKDROP_TYPE. DWMSBT_TRANSIENTWINDOW (3) maps to Acrylic.
    dark_applied = _set_dwm_int(hwnd, 20, int(dark))
    if not dark_applied:
        _set_dwm_int(hwnd, 19, int(dark))
    _set_dwm_int(hwnd, 33, 2)
    # 34: DWMWA_BORDER_COLOR. -2 is DWMWA_COLOR_NONE and prevents the
    # light one-pixel resize border from leaking through dark rounded corners.
    _set_dwm_int(hwnd, 34, -2)
    return _set_dwm_int(hwnd, 38, 3)


def apply_windows_dialog_frame(window: QWidget, dark: bool) -> bool:
    """Keep native dialog corners and borders consistent with the app theme."""

    if sys.platform != "win32":
        return False

    hwnd = int(window.winId())
    dark_applied = _set_dwm_int(hwnd, 20, int(dark))
    if not dark_applied:
        dark_applied = _set_dwm_int(hwnd, 19, int(dark))
    _set_dwm_int(hwnd, 33, 2)
    border_applied = _set_dwm_int(hwnd, 34, -2)
    return dark_applied or border_applied


def suppress_windows_popup_frame(window: QWidget) -> bool:
    """Disable DWM's rectangular border around a custom transparent popup."""

    if sys.platform != "win32":
        return False

    hwnd = int(window.winId())
    # The popup keeps Qt.Popup and its native close/focus behavior. DWM is only
    # asked not to add another rounded frame or a light one-pixel border.
    _set_dwm_int(hwnd, 33, 1)
    return _set_dwm_int(hwnd, 34, -2)


__all__ = [
    "THEME_MODES",
    "apply_windows_backdrop",
    "apply_windows_dialog_frame",
    "normalize_theme_mode",
    "resolve_dark_theme",
    "suppress_windows_popup_frame",
    "system_prefers_dark",
]

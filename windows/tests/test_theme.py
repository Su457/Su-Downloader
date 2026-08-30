import ui.theme as theme

from config.settings import ConfigManager
from ui.styles import build_app_style, theme_tokens
from ui.theme import normalize_theme_mode, resolve_dark_theme


def test_theme_mode_normalization_and_resolution() -> None:
    assert normalize_theme_mode("dark") == "dark"
    assert normalize_theme_mode("LIGHT") == "light"
    assert normalize_theme_mode("unknown") == "system"
    assert resolve_dark_theme("dark", system_dark=False) is True
    assert resolve_dark_theme("light", system_dark=True) is False
    assert resolve_dark_theme("system", system_dark=True) is True


def test_theme_uses_neutral_apple_system_colors() -> None:
    dark = theme_tokens(True)
    light = theme_tokens(False)

    assert dark["accent"] == "#0A84FF"
    assert light["accent"] == "#007AFF"
    assert "#8b5cf6" not in build_app_style(True).lower()
    assert "#8b5cf6" not in build_app_style(False).lower()
    assert "QFrame#GlassComboPopup" in build_app_style(True)
    assert "QAbstractItemView#GlassComboPopupView" in build_app_style(False)


def test_config_defaults_to_following_the_system(tmp_path) -> None:
    config = ConfigManager(tmp_path / "config.json")
    assert config.get("appearance.theme_mode") == "system"

    config.set("appearance.theme_mode", "light", save=True)
    assert ConfigManager(tmp_path / "config.json").get("appearance.theme_mode") == "light"


def test_dwm_frames_disable_light_native_borders(monkeypatch) -> None:
    calls: list[tuple[int, int, int]] = []

    class Window:
        @staticmethod
        def winId() -> int:  # noqa: N802 - Qt-compatible test stub
            return 101

    monkeypatch.setattr(theme.sys, "platform", "win32")
    monkeypatch.setattr(
        theme,
        "_set_dwm_int",
        lambda hwnd, attribute, value: calls.append((hwnd, attribute, value)) or True,
    )

    assert theme.suppress_windows_popup_frame(Window()) is True
    assert calls == [(101, 33, 1), (101, 34, -2)]

    calls.clear()
    assert theme.apply_windows_backdrop(Window(), dark=True) is True
    assert (101, 34, -2) in calls
    assert (101, 38, 3) in calls

# FlClash shared UI
Source: https://github.com/chen08209/FlClash
Version: v0.9.2
Commit: 7fd417fb9a9a277c6a9339a8ac87f907df7c25f7
License: GPL-3.0 (see LICENSE).
Copyright and authorship remain with the upstream contributors.

Imported on 2026-10-25 for Su Downloader's Android Flutter UI.
Only lib/ui, its two pure common helpers and shaders are included.
Local adaptation: shader asset identifiers include the package prefix.
Further changes must be documented here; proxy-client business code is excluded.

2026-10-26 adaptation: popup.dart prefers card context menus below their row when space permits; the existing safe-area fallback remains.

2026-12-19. SegmentedControl accepts an optional selection indicator for the
history page. Other controls use the original alignment animation.

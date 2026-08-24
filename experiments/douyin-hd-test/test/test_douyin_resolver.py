from __future__ import annotations

import sys
import unittest
from pathlib import Path


SRC_DIR = Path(__file__).resolve().parents[1] / "src"
if str(SRC_DIR) not in sys.path:
    sys.path.insert(0, str(SRC_DIR))

from douyin_hd_test.douyin_resolver import (
    ResolverError,
    extract_video_id,
    select_audio_candidate,
    select_video_candidate,
)


class DouyinResolverUnitTest(unittest.TestCase):
    def test_extracts_video_id(self) -> None:
        self.assertEqual(
            extract_video_id("https://www.douyin.com/video/7653784649063524773"),
            "7653784649063524773",
        )

    def test_selects_highest_resolution_then_fps(self) -> None:
        formats = [
            {"urls": ["https://cdn/1080"], "width": 1920, "height": 1080, "fps": 60},
            {
                "urls": ["https://cdn/4k"],
                "width": 3840,
                "height": 2160,
                "fps": 60,
                "isH265": True,
            },
            {"urls": ["https://cdn/1440"], "width": 2560, "height": 1440, "fps": 60},
        ]
        self.assertEqual(select_video_candidate(formats)["urls"][0], "https://cdn/4k")

    def test_selects_requested_resolution_and_fps(self) -> None:
        formats = [
            {"urls": ["https://cdn/4k30"], "width": 3840, "height": 2160, "fps": 30},
            {"urls": ["https://cdn/4k60"], "width": 3840, "height": 2160, "fps": 60},
            {"urls": ["https://cdn/2k60"], "width": 2560, "height": 1440, "fps": 60},
        ]
        selected = select_video_candidate(formats, quality="2160", fps=30)
        self.assertEqual(selected["urls"][0], "https://cdn/4k30")

    def test_rejects_unavailable_fps(self) -> None:
        formats = [
            {"urls": ["https://cdn/4k30"], "width": 3840, "height": 2160, "fps": 30},
        ]
        with self.assertRaisesRegex(ResolverError, "60fps"):
            select_video_candidate(formats, quality="2160", fps=60)

    def test_rejects_candidates_without_urls(self) -> None:
        with self.assertRaises(ResolverError):
            select_video_candidate([{"width": 3840, "height": 2160}])

    def test_selects_highest_bitrate_audio(self) -> None:
        formats = [
            {"urls": ["https://cdn/low"], "bitrate": 64000},
            {"urls": ["https://cdn/high"], "bitrate": 128000},
        ]
        self.assertEqual(select_audio_candidate(formats)["urls"][0], "https://cdn/high")


if __name__ == "__main__":
    unittest.main()

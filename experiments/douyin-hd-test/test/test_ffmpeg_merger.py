from __future__ import annotations

import subprocess
import sys
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch


SRC_DIR = Path(__file__).resolve().parents[1] / "src"
if str(SRC_DIR) not in sys.path:
    sys.path.insert(0, str(SRC_DIR))

from douyin_hd_test.ffmpeg_merger import FFmpegMerger


class FFmpegMergerUnitTest(unittest.TestCase):
    def test_merge_uses_stream_copy(self) -> None:
        merger = FFmpegMerger(ffmpeg="ffmpeg-test", ffprobe="ffprobe-test")
        completed = subprocess.CompletedProcess([], 0, stdout="", stderr="")
        with TemporaryDirectory() as directory, patch(
            "douyin_hd_test.ffmpeg_merger.subprocess.run", return_value=completed
        ) as run:
            root = Path(directory)
            merger.merge(root / "video.mp4", root / "audio.mp4", root / "output.mp4")
        command = run.call_args.args[0]
        self.assertIn("-c", command)
        self.assertEqual(command[command.index("-c") + 1], "copy")
        self.assertEqual(Path(command[-1]).name, "output.mp4")


if __name__ == "__main__":
    unittest.main()

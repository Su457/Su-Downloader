from __future__ import annotations

from dataclasses import dataclass, field
from typing import Literal


@dataclass(frozen=True, slots=True)
class MediaStream:
    media_type: Literal["video", "audio"]
    label: str
    codec: str
    codec_tag: str
    urls: tuple[str, ...] = field(repr=False)
    width: int | None = None
    height: int | None = None
    fps: float | None = None
    bitrate: int | None = None
    filesize: int | None = None
    sample_rate: int | None = None
    channels: int | None = None

    @property
    def url(self) -> str:
        if not self.urls:
            raise ValueError(f"{self.media_type} stream has no URL")
        return self.urls[0]


@dataclass(frozen=True, slots=True)
class ResolvedMedia:
    video_id: str
    title: str
    author: str
    duration: float | None
    webpage_url: str
    video_stream: MediaStream
    audio_stream: MediaStream
    candidate_count: int

    @property
    def uses_muxed_source(self) -> bool:
        return self.video_stream.url == self.audio_stream.url

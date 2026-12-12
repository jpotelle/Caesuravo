"""Check Abogen's merged recording without loading an entire audiobook into RAM."""

import mmap
import re
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path

from imageio_ffmpeg import get_ffmpeg_exe


@dataclass(frozen=True)
class Recording:
    path: Path
    milliseconds: int
    source: str
    opus: bool


def _frame_size(data, pos):
    """Length of one MPEG Layer III frame, including its header and padding."""
    if pos + 4 > len(data):
        return 0
    header = int.from_bytes(data[pos : pos + 4], "big")
    version = (header >> 19) & 3
    rate = (header >> 10) & 3
    index = (header >> 12) & 15
    if (
        header >> 21 != 0x7FF
        or version == 1
        or (header >> 17) & 3 != 1
        or rate == 3
        or index in (0, 15)
    ):
        raise ValueError(f"Invalid MP3 frame at byte {pos:,}.")
    hz = (44100, 48000, 32000)[rate] // {3: 1, 2: 2, 0: 4}[version]
    if version == 3:
        kbps = (0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        scale = 144000
    else:
        kbps = (0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
        scale = 72000
    return scale * kbps[index] // hz + ((header >> 9) & 1)


def _mp3_bounds(data):
    # FFmpeg rewrites the ID3 tag and the first (Xing/Info) frame on close.
    start = 0
    if data[:3] == b"ID3":
        size = 0
        for b in data[6:10]:
            size = (size << 7) | (b & 127)
        start = 10 + size
    first = _frame_size(data, start)
    if not first or start + first > len(data):
        raise ValueError("MP3 contains no complete frame.")
    header = data[start + 4 : start + 48]
    if b"Xing" in header or b"Info" in header:
        start += first
    end = start
    while end < len(data):
        size = _frame_size(data, end)
        if not size or end + size > len(data):
            break
        end += size
    if end == start:
        raise ValueError("MP3 contains no usable narration.")
    return start, end


def _opus_complete(data):
    if data[28:36] != b"OpusHead":
        raise ValueError("Expected an Ogg Opus recording.")
    offset = 0
    while offset < len(data):
        if offset + 27 > len(data):
            return False
        if data[offset : offset + 4] != b"OggS":
            raise ValueError("Invalid Ogg page.")
        segments = data[offset + 26]
        body = offset + 27 + segments
        last = bool(data[offset + 5] & 4)
        offset = body + sum(data[offset + 27 : body])
        if last:
            return offset == len(data)
    return False


def _matches(embedded, candidate, opus):
    # An embedded stream may be a prefix. A similar length or filename isn't proof.
    if opus:
        a, b, end = 0, 0, len(embedded)
    else:
        a, end = _mp3_bounds(embedded)
        b, final = _mp3_bounds(candidate)
        if final != len(candidate):
            raise ValueError("Standalone MP3 ends in a partial frame.")
    if len(candidate) - b < end - a:
        return False
    while a < end:
        n = min(1024 * 1024, end - a)
        if embedded[a : a + n] != candidate[b : b + n]:
            return False
        a += n
        b += n
    return True


def _candidates(book, original, opus):
    stems = {book.stem, re.sub(r"\s*\(\d+\)$", "", book.stem), Path(original).stem}
    extensions = (".opus", ".ogg") if opus else (".mp3",)
    return sorted(
        {
            book.with_name(stem + ext)
            for stem in stems
            if stem
            for ext in extensions
            if book.with_name(stem + ext).is_file()
        }
    )


def _ffmpeg(path, opus):
    # Force a local audio demuxer. Never interpret the input as a playlist.
    return [
        get_ffmpeg_exe(),
        "-nostdin",
        "-v",
        "error",
        "-xerror",
        "-protocol_whitelist",
        "file",
        "-f",
        "ogg" if opus else "mp3",
        "-i",
        str(path),
    ]


def _duration(path, opus):
    # Decode to a pipe. A VBR bitrate estimate can be minutes off for an unfinished file.
    cmd = _ffmpeg(path, opus) + ["-map", "0:a:0", "-ac", "1", "-ar", "24000", "-f", "s16le", "-"]
    size = 0
    with subprocess.Popen(cmd, stdout=subprocess.PIPE) as proc:
        while block := proc.stdout.read(1024 * 1024):
            size += len(block)
    if proc.returncode or not size:
        raise ValueError("FFmpeg could not decode the complete recording.")
    return round(size / 48)


def prepare(book, embedded, original, explicit=None):
    opus = original.lower().endswith((".opus", ".ogg"))
    if not opus and not original.lower().endswith(".mp3"):
        raise ValueError("Choose an Abogen export with MP3 or Opus audio.")
    target = embedded.with_name("narration.ogg" if opus else "narration.mp3")
    candidates = [explicit] if explicit else _candidates(book, original, opus)
    with (
        embedded.open("rb") as stream,
        mmap.mmap(stream.fileno(), 0, access=mmap.ACCESS_READ) as data,
    ):
        matches = []
        for path in candidates:
            with path.open("rb") as fh, mmap.mmap(fh.fileno(), 0, access=mmap.ACCESS_READ) as other:
                if _matches(data, other, opus) and (not opus or _opus_complete(other)):
                    matches.append(path)
        if len(matches) > 1:
            raise ValueError("Multiple matching recordings. Select one with --audio.")
        if candidates and not matches:
            raise ValueError("No matching finalized recording. Check the pair or specify --audio.")
        if matches:
            shutil.copyfile(matches[0], target)
            source = f"Standalone {matches[0].name} (copied without re-encoding)"
        elif opus:
            if not _opus_complete(data):
                raise ValueError("Truncated Opus. Supply the matching standalone .opus file.")
            target = embedded
            source = "Complete embedded Opus"
        else:
            _, end = _mp3_bounds(data)
            discarded = len(data) - end
            source = (
                f"Embedded MP3 recovery (rebuilt seek index, dropped {discarded} partial bytes)"
            )
    if not opus and not matches:
        # Only the private temporary extraction is truncated. Copy all complete audio frames.
        with embedded.open("r+b") as fh:
            fh.truncate(end)
        subprocess.run(
            _ffmpeg(embedded, False)
            + [
                "-map",
                "0:a:0",
                "-c:a",
                "copy",
                "-write_xing",
                "1",
                "-id3v2_version",
                "3",
                str(target),
            ],
            check=True,
        )
    return Recording(target, _duration(target, opus), source, opus)

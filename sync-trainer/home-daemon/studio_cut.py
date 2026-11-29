"""Clip Studio v4 render options for the Core Pipeline Stage 4 cut.

Everything here produces a real effect in the composed MP4:

* ``strip_silence``  – ffmpeg ``silencedetect`` finds internal pauses in the talking-head audio and
  the matching video/audio spans are removed (clause / overlay windows are remapped).
* ``punch_in``       – every second talking-head clause is reframed with a 1.12x centre crop
  (classic jump-cut punch-in).
* ``captions``       – each clause's spoken text is burned in as a lower caption band during its
  window.
* ``aspect``         – ``"9:16"`` renders 720x1280, ``"16:9"`` renders 1280x720.
* ``look``           – Newsroom look: optional generated backdrop plate (presenter is framed in a
  window over the blurred plate), studio brightness in EV (linear RGB gain 2^EV), warm/cool
  colour temperature, film grain, and a 1dp presenter border.
"""

from __future__ import annotations

import base64
import io
import json
import logging
import os
import re
import shutil
import subprocess
import urllib.parse
import urllib.request
import uuid
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Mapping, Sequence

from bailian_quota import (
    active_bailian_quota_block,
    clear_bailian_quota_state,
    record_bailian_quota_exhausted,
)

SILENCE_NOISE_DB = -32.0
SILENCE_MIN_GAP_SEC = 0.25
# Silence kept on each side of a removed pause so cuts do not clip word onsets/tails.
SILENCE_KEEP_PAD_MS = 90
PUNCH_IN_SCALE = 1.12
# wan3.0-video generates at most 30 s per clip (Bailian model card).
WAN_MAX_CLIP_SEC = 30
WARM_TEMPERATURE_K = 4800
COOL_TEMPERATURE_K = 7800
GRAIN_STRENGTH = 10
LOOK_LIGHT_VALUES = ("warm", "cool", "neutral")
BREAKING_STYLE_VALUES = ("breaking", "developing", "exclusive", "alert_stat", "clean")
BROLL_FRAMING_VALUES = ("pip", "full", "split")
TRANSITION_VALUES = ("cut", "fade", "wipeleft", "wiperight", "slideup", "dissolve", "fadeblack")
ALLOWED_BROLL_IMAGE_EXTS = frozenset({"png", "jpg", "jpeg", "webp"})
ALLOWED_BROLL_VIDEO_EXTS = frozenset({"mp4", "mov"})
ALLOWED_BROLL_MEDIA_EXTS = ALLOWED_BROLL_IMAGE_EXTS | ALLOWED_BROLL_VIDEO_EXTS
DEFAULT_ACCENT_HEX = "#D71921"
ASPECT_SIZES: dict[str, tuple[int, int]] = {"9:16": (720, 1280), "16:9": (1280, 720)}
ASPECT_SIZES_1080P: dict[str, tuple[int, int]] = {"9:16": (1080, 1920), "16:9": (1920, 1080)}
_HEX_COLOR_RE = re.compile(r"^#[0-9A-Fa-f]{6}$")
_BROLL_MEDIA_FILENAME_RE = re.compile(r"^(?:bmedia|broll)_[0-9a-f]{8,24}\.(?:png|jpg|jpeg|webp|mp4|mov)$")


def _hex_to_rgba(hex_str: str | None) -> tuple[int, int, int, int] | None:
    raw = str(hex_str or "").strip()
    if not _HEX_COLOR_RE.match(raw):
        return None
    return (int(raw[1:3], 16), int(raw[3:5], 16), int(raw[5:7], 16), 255)


def _contrast_fg(rgba: tuple[int, int, int, int]) -> tuple[int, int, int, int]:
    luma = 0.2126 * rgba[0] + 0.7152 * rgba[1] + 0.0722 * rgba[2]
    return (10, 11, 14, 255) if luma >= 155.0 else (255, 255, 255, 255)


def _probe_video_dims(mp4_path: Path) -> tuple[int, int]:
    proc = subprocess.run(
        [
            "ffprobe",
            "-v",
            "error",
            "-select_streams",
            "v:0",
            "-show_entries",
            "stream=width,height",
            "-of",
            "json",
            str(mp4_path),
        ],
        capture_output=True,
        text=True,
        check=False,
        timeout=30,
    )
    if proc.returncode != 0:
        return (0, 0)
    try:
        streams = json.loads(proc.stdout or "{}").get("streams") or []
        if streams:
            return (int(streams[0].get("width") or 0), int(streams[0].get("height") or 0))
    except Exception:
        pass
    return (0, 0)

_SILENCE_START_RE = re.compile(r"silence_start:\s*(-?[0-9.]+)")
_SILENCE_END_RE = re.compile(r"silence_end:\s*(-?[0-9.]+)")
_PLATE_ID_RE = re.compile(r"^plate_[0-9a-f]{12}$")


@dataclass(frozen=True)
class StudioLook:
    plate_id: str | None = None
    blur_percent: int = 0
    brightness_ev: float = 0.0
    light: str = "neutral"
    accent_hex: str = DEFAULT_ACCENT_HEX
    grain: bool = False
    border: bool = False

    @staticmethod
    def from_payload(raw: Any) -> "StudioLook":
        if raw is None:
            return StudioLook()
        if not isinstance(raw, dict):
            raise ValueError("render_options.look must be an object")
        plate_id = raw.get("plate_id")
        if plate_id is not None:
            plate_id = str(plate_id).strip() or None
            if plate_id is not None and not _PLATE_ID_RE.match(plate_id):
                raise ValueError(f"Invalid look plate_id: {plate_id!r}")
        try:
            blur = int(raw.get("blur_percent") or 0)
            ev = float(raw.get("brightness_ev") or 0.0)
        except (TypeError, ValueError) as exc:
            raise ValueError("look.blur_percent must be int and look.brightness_ev a number") from exc
        if not 0 <= blur <= 100:
            raise ValueError("look.blur_percent must be within 0..100")
        if not -3.0 <= ev <= 3.0:
            raise ValueError("look.brightness_ev must be within -3..3")
        light = str(raw.get("light") or "neutral").strip().lower()
        if light not in LOOK_LIGHT_VALUES:
            raise ValueError(f"look.light must be one of {LOOK_LIGHT_VALUES}")
        raw_accent = str(raw.get("accent_hex") or DEFAULT_ACCENT_HEX).strip().upper()
        if not _HEX_COLOR_RE.match(raw_accent):
            raise ValueError(f"look.accent_hex must be #RRGGBB, got {raw_accent!r}")
        return StudioLook(
            plate_id=plate_id,
            blur_percent=blur,
            brightness_ev=round(ev, 2),
            light=light,
            accent_hex=raw_accent,
            grain=bool(raw.get("grain", False)),
            border=bool(raw.get("border", False)),
        )


@dataclass(frozen=True)
class StudioRenderOptions:
    strip_silence: bool = False
    punch_in: bool = False
    captions: bool = False
    aspect: str = "9:16"
    breaking_style: str = "breaking"
    chyron_headline: str = ""
    chyron_subline: str = ""
    show_lower_third: bool = True
    show_brand_bug: bool | None = None
    corner_bug_text: str = "LIVE"
    broll_framing: str = "pip"
    default_transition: str = "cut"
    look: StudioLook = field(default_factory=StudioLook)

    @staticmethod
    def from_payload(raw: Any) -> "StudioRenderOptions":
        if raw is None:
            return StudioRenderOptions()
        if not isinstance(raw, dict):
            raise ValueError("render_options must be an object")
        aspect = str(raw.get("aspect") or "9:16").strip()
        if aspect not in ASPECT_SIZES:
            raise ValueError(f"render_options.aspect must be one of {sorted(ASPECT_SIZES)}")
        bstyle = str(raw.get("breaking_style") or "breaking").strip().lower()
        if bstyle not in BREAKING_STYLE_VALUES:
            bstyle = "breaking"
        framing = str(raw.get("broll_framing") or "pip").strip().lower()
        if framing not in BROLL_FRAMING_VALUES:
            raise ValueError(f"render_options.broll_framing must be one of {BROLL_FRAMING_VALUES}")
        def_trans = str(raw.get("default_transition") or "cut").strip().lower()
        if def_trans not in TRANSITION_VALUES:
            def_trans = "cut"
        raw_show_bug = raw.get("show_brand_bug")
        show_bug: bool | None = bool(raw_show_bug) if raw_show_bug is not None else None
        raw_show_lt = raw.get("show_lower_third")
        show_lt = True if raw_show_lt is None else bool(raw_show_lt)
        return StudioRenderOptions(
            strip_silence=bool(raw.get("strip_silence", False)),
            punch_in=bool(raw.get("punch_in", False)),
            captions=bool(raw.get("captions", False)),
            aspect=aspect,
            breaking_style=bstyle,
            chyron_headline=str(raw.get("chyron_headline") or "").strip()[:64],
            chyron_subline=str(raw.get("chyron_subline") or "").strip()[:80],
            show_lower_third=show_lt,
            show_brand_bug=show_bug,
            corner_bug_text=str(raw.get("corner_bug_text") or "LIVE").strip()[:28] or "LIVE",
            broll_framing=framing,
            default_transition=def_trans,
            look=StudioLook.from_payload(raw.get("look")),
        )


# ---------------------------------------------------------------------------
# Silence detection & time remapping
# ---------------------------------------------------------------------------


def parse_silencedetect_log(log_text: str, total_ms: int) -> list[tuple[int, int]]:
    """Parses ffmpeg ``silencedetect`` stderr into internal (start_ms, end_ms) gaps.

    Leading and trailing silence is ignored (it is not a gap between words). Each gap is shrunk
    by ``SILENCE_KEEP_PAD_MS`` on both sides; gaps that vanish after padding are dropped.
    """
    starts = [float(m.group(1)) for m in _SILENCE_START_RE.finditer(log_text)]
    ends = [float(m.group(1)) for m in _SILENCE_END_RE.finditer(log_text)]
    gaps: list[tuple[int, int]] = []
    for idx, start_s in enumerate(starts):
        end_s = ends[idx] if idx < len(ends) else total_ms / 1000.0
        start_ms = int(round(max(0.0, start_s) * 1000.0))
        end_ms = int(round(end_s * 1000.0))
        if start_ms <= 0 or end_ms >= total_ms:
            continue
        start_ms += SILENCE_KEEP_PAD_MS
        end_ms -= SILENCE_KEEP_PAD_MS
        if end_ms - start_ms >= 60:
            gaps.append((start_ms, end_ms))
    return gaps


def detect_silence_gaps(media_path: Path, total_ms: int) -> list[tuple[int, int]]:
    ffmpeg_bin = shutil.which("ffmpeg")
    if not ffmpeg_bin:
        raise RuntimeError("ffmpeg is not installed on this Mac rig.")
    proc = subprocess.run(
        [
            ffmpeg_bin,
            "-hide_banner",
            "-nostats",
            "-i",
            str(media_path),
            "-map",
            "0:a:0",
            "-af",
            f"silencedetect=noise={SILENCE_NOISE_DB}dB:d={SILENCE_MIN_GAP_SEC}",
            "-f",
            "null",
            "-",
        ],
        capture_output=True,
        text=True,
        check=False,
        timeout=180,
    )
    if proc.returncode != 0:
        tail = (proc.stderr or "").strip().splitlines()[-3:]
        raise RuntimeError("ffmpeg silencedetect failed: " + " | ".join(tail))
    return parse_silencedetect_log(proc.stderr or "", total_ms)


def keep_segments(total_ms: int, gaps: Sequence[tuple[int, int]]) -> list[tuple[int, int]]:
    out: list[tuple[int, int]] = []
    cursor = 0
    for start, end in sorted(gaps):
        if start > cursor:
            out.append((cursor, start))
        cursor = max(cursor, end)
    if cursor < total_ms:
        out.append((cursor, total_ms))
    return out


def remap_ms(ms: int, gaps: Sequence[tuple[int, int]]) -> int:
    """Maps a timestamp in the original media onto the silence-stripped timeline."""
    removed = 0
    for start, end in sorted(gaps):
        if ms >= end:
            removed += end - start
        elif ms > start:
            removed += ms - start
    return max(0, ms - removed)


# ---------------------------------------------------------------------------
# Cut edits: per-clip trim / split (edit ranges) and timed B-roll segments
# ---------------------------------------------------------------------------

MIN_EDIT_RANGE_MS = 100
MIN_BROLL_SEGMENT_MS = 200


def merge_ranges(ranges: Sequence[tuple[int, int]]) -> list[tuple[int, int]]:
    """Sorts and merges overlapping/adjacent (start_ms, end_ms) ranges; drops empty ones."""
    out: list[tuple[int, int]] = []
    for start, end in sorted((int(s), int(e)) for s, e in ranges if int(e) > int(s)):
        if out and start <= out[-1][1]:
            out[-1] = (out[-1][0], max(out[-1][1], end))
        else:
            out.append((start, end))
    return out


def complement_ranges(keep: Sequence[tuple[int, int]], total_ms: int) -> list[tuple[int, int]]:
    """Removed (gap) ranges of [0, total_ms] that are not inside any kept range."""
    gaps: list[tuple[int, int]] = []
    cursor = 0
    for start, end in merge_ranges(keep):
        start, end = max(0, start), min(total_ms, end)
        if start > cursor:
            gaps.append((cursor, start))
        cursor = max(cursor, end)
    if cursor < total_ms:
        gaps.append((cursor, total_ms))
    return gaps


def parse_edit_ranges(raw: Any, total_ms: int) -> list[tuple[int, int]] | None:
    """Parses the app's `edit_ranges` (talking-head source ms kept after trim/split).

    Returns the merged kept ranges, or None when there is no edit (missing, empty, or the
    ranges keep the whole source).
    """
    if raw is None:
        return None
    if not isinstance(raw, list):
        raise ValueError("edit_ranges must be a list")
    ranges: list[tuple[int, int]] = []
    for item in raw:
        if isinstance(item, dict):
            start, end = item.get("start_ms"), item.get("end_ms")
        elif isinstance(item, (list, tuple)) and len(item) == 2:
            start, end = item
        else:
            raise ValueError("edit_ranges items must be {start_ms, end_ms}")
        try:
            s_ms, e_ms = int(start), int(end)
        except (TypeError, ValueError) as exc:
            raise ValueError("edit_ranges start_ms/end_ms must be integers") from exc
        s_ms, e_ms = max(0, s_ms), min(total_ms, e_ms)
        if e_ms - s_ms >= MIN_EDIT_RANGE_MS:
            ranges.append((s_ms, e_ms))
    if not ranges:
        if raw:
            raise ValueError("edit_ranges removes the whole video")
        return None
    merged = merge_ranges(ranges)
    if not complement_ranges(merged, total_ms):
        return None
    return merged


_SEGMENT_SOURCE_KEYS = (
    "broll_caption",
    "b_roll_prompt",
    "broll_media_id",
    "broll_media_base64",
    "broll_media_ext",
    "b_roll_sha",
    "broll_framing",
    "transition",
    "transition_duration_ms",
)


def parse_broll_segments(raw: Any) -> list[dict[str, Any]] | None:
    """Parses `broll_segments` ({id, start_ms, duration_ms, ...source}) into clause-like cutaway items.

    start_ms is in talking-head source time; returns None when the key is absent (legacy request).
    """
    if raw is None:
        return None
    if not isinstance(raw, list):
        raise ValueError("broll_segments must be a list")
    items: list[dict[str, Any]] = []
    for idx, seg in enumerate(raw):
        if not isinstance(seg, dict):
            raise ValueError("broll_segments items must be objects")
        try:
            start = max(0, int(seg.get("start_ms") or 0))
            dur = int(seg.get("duration_ms") or 0)
        except (TypeError, ValueError) as exc:
            raise ValueError("broll_segments start_ms/duration_ms must be integers") from exc
        if dur < MIN_BROLL_SEGMENT_MS:
            continue
        item: dict[str, Any] = {
            "id": str(seg.get("id") or f"seg_{idx}"),
            "spoken_text": "",
            "start_ms": start,
            "end_ms": start + dur,
            "segment_mode": "BROLL_CUTAWAY",
            "origin_clause_id": str(seg.get("origin_clause_id") or ""),
        }
        for key in _SEGMENT_SOURCE_KEYS:
            if seg.get(key) not in (None, ""):
                item[key] = seg[key]
        items.append(item)
    items.sort(key=lambda it: (it["start_ms"], it["id"]))
    return items


def apply_broll_segments_to_clauses(
    clauses: list[Any], segments: list[dict[str, Any]]
) -> tuple[list[dict[str, Any]], bool]:
    """Expresses timed B-roll segments as per-clause cutaways for renderers that only know clauses.

    Returns (clauses, aligned). aligned is False when some segment does not cover exactly one
    clause window, in which case only the segment-aware FFmpeg compositor can honor the timing.
    """
    out = [dict(c) for c in clauses if isinstance(c, dict)]
    for c in out:
        c["segment_mode"] = "TALKING_HEAD"
    aligned = True
    for seg in segments:
        match = next(
            (
                c for c in out
                if int(c.get("start_ms") or 0) == seg["start_ms"] and int(c.get("end_ms") or 0) == seg["end_ms"]
            ),
            None,
        )
        if match is None:
            aligned = False
            continue
        match["segment_mode"] = "BROLL_CUTAWAY"
        for key in _SEGMENT_SOURCE_KEYS:
            if key in seg:
                match[key] = seg[key]
    return out, aligned


def _strip_silence(src_mp4: Path, out_mp4: Path, segments: Sequence[tuple[int, int]]) -> None:
    expr = "+".join(f"between(t,{s / 1000.0:.3f},{e / 1000.0:.3f})" for s, e in segments)
    cmd = [
        "ffmpeg",
        "-y",
        "-i",
        str(src_mp4),
        "-filter_complex",
        f"[0:v]select='{expr}',setpts=N/FRAME_RATE/TB[v];[0:a]aselect='{expr}',asetpts=N/SR/TB[a]",
        "-map",
        "[v]",
        "-map",
        "[a]",
        "-c:v",
        "libx264",
        "-preset",
        "fast",
        "-crf",
        "18",
        "-pix_fmt",
        "yuv420p",
        "-c:a",
        "aac",
        "-b:a",
        "192k",
        str(out_mp4),
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if proc.returncode != 0 or not out_mp4.is_file() or out_mp4.stat().st_size == 0:
        tail = (proc.stderr or "").strip().splitlines()[-3:]
        raise RuntimeError("ffmpeg strip-silence failed: " + " | ".join(tail))


def pick_split_points(total_ms: int, gaps: Sequence[tuple[int, int]], max_chunk_ms: int) -> list[int]:
    """Cut points so every chunk is <= max_chunk_ms, preferring the middle of a pause."""
    points: list[int] = []
    start = 0
    while total_ms - start > max_chunk_ms:
        limit = start + max_chunk_ms
        mids = [(s + e) // 2 for s, e in gaps if start + 1000 < (s + e) // 2 <= limit]
        cut = max(mids) if mids else limit
        points.append(cut)
        start = cut
    return points


def _probe_ms(media: Path) -> int:
    proc = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", str(media)],
        capture_output=True, text=True, check=False, timeout=30,
    )
    try:
        return max(0, int(round(float(proc.stdout.strip()) * 1000.0)))
    except ValueError:
        return 0


def split_wav_at_pauses(wav: Path, work_dir: Path, *, max_chunk_sec: int) -> list[Path]:
    """Splits a voice WAV into <= max_chunk_sec pieces at natural pauses (real silencedetect)."""
    total_ms = _probe_ms(wav)
    gaps = detect_silence_gaps(wav, total_ms) if total_ms > 0 else []
    points = pick_split_points(total_ms, gaps, max_chunk_sec * 1000)
    bounds = [0, *points, total_ms]
    out: list[Path] = []
    for i in range(len(bounds) - 1):
        piece = work_dir / f"voice_chunk_{i}.wav"
        proc = subprocess.run(
            ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error", "-i", str(wav),
             "-ss", f"{bounds[i] / 1000.0:.3f}", "-to", f"{bounds[i + 1] / 1000.0:.3f}", "-c:a", "pcm_s16le", str(piece)],
            capture_output=True, text=True, check=False,
        )
        if proc.returncode != 0 or not piece.is_file():
            raise RuntimeError(f"ffmpeg voice split failed: {(proc.stderr or '').strip()[-300:]}")
        out.append(piece)
    return out


def concat_mp4_segments(segments: Sequence[Path], out_mp4: Path) -> Path:
    """Joins talking-head segments into one MP4 (re-encoded so codecs/timebases always match)."""
    cmd = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error"]
    for seg in segments:
        cmd.extend(["-i", str(seg)])
    n = len(segments)
    labels = "".join(f"[{i}:v][{i}:a]" for i in range(n))
    cmd.extend([
        "-filter_complex", f"{labels}concat=n={n}:v=1:a=1[v][a]",
        "-map", "[v]", "-map", "[a]",
        "-c:v", "libx264", "-preset", "fast", "-crf", "18", "-pix_fmt", "yuv420p",
        "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", str(out_mp4),
    ])
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if proc.returncode != 0 or not out_mp4.is_file():
        raise RuntimeError(f"ffmpeg segment concat failed: {(proc.stderr or '').strip()[-300:]}")
    return out_mp4


# ---------------------------------------------------------------------------
# Backdrop plate generation (Bailian `bl image generate`)
# ---------------------------------------------------------------------------


def plate_path(plates_dir: Path, plate_id: str) -> Path | None:
    if not _PLATE_ID_RE.match(plate_id):
        return None
    candidate = (plates_dir / f"{plate_id}.png").resolve()
    if candidate.parent != plates_dir.resolve() or not candidate.is_file():
        return None
    return candidate


def broll_media_dir(plates_dir: Path) -> Path:
    d = plates_dir / "broll_media"
    d.mkdir(parents=True, exist_ok=True)
    return d


def broll_media_path(plates_dir: Path, filename: str) -> Path | None:
    clean = str(filename or "").strip()
    if not _BROLL_MEDIA_FILENAME_RE.match(clean):
        return None
    root = broll_media_dir(plates_dir).resolve()
    candidate = (root / clean).resolve()
    if candidate.parent != root or not candidate.is_file():
        return None
    return candidate


def resolve_broll_media_ref(plates_dir: Path, raw_ref: str) -> Path | None:
    """Resolves a B-roll filename or URL (e.g. ``/v1/broll-media/broll_...png`` or ``/v1/renders/...``)."""
    raw = str(raw_ref or "").strip()
    if not raw:
        return None
    path_part = urllib.parse.urlsplit(raw).path
    clean = Path(path_part).name.strip()
    if not _BROLL_MEDIA_FILENAME_RE.match(clean):
        return None
    in_broll = broll_media_path(plates_dir, clean)
    if in_broll is not None:
        return in_broll
    renders_root = plates_dir.parent.resolve()
    in_renders = (renders_root / clean).resolve()
    if in_renders.parent == renders_root and in_renders.is_file():
        return in_renders
    return None


def save_broll_media_bytes(plates_dir: Path, raw_bytes: bytes, ext: str) -> dict[str, Any]:
    clean_ext = str(ext or "").strip().lower().lstrip(".")
    if clean_ext == "jpeg":
        clean_ext = "jpg"
    if clean_ext not in ALLOWED_BROLL_MEDIA_EXTS:
        raise ValueError(f"Unsupported B-roll media extension: {ext!r}")
    if not raw_bytes:
        raise ValueError("B-roll media payload is empty")
    media_id = f"bmedia_{uuid.uuid4().hex[:12]}.{clean_ext}"
    target = broll_media_dir(plates_dir) / media_id
    tmp = target.with_suffix(f".{clean_ext}.tmp")
    tmp.write_bytes(raw_bytes)
    tmp.replace(target)
    return {
        "media_id": media_id,
        "url": f"/v1/broll-media/{media_id}",
        "ext": clean_ext,
        "is_video": clean_ext in ALLOWED_BROLL_VIDEO_EXTS,
        "size_bytes": len(raw_bytes),
    }


def _generate_backdrop_via_openai(
    full_prompt: str,
    aspect: str,
    work: Path,
    *,
    base_url: str | None = None,
) -> Path:
    api_key = os.environ.get("OPENAI_API_KEY", "").strip()
    if not api_key:
        raise RuntimeError("OPENAI_API_KEY is not configured for backdrop generation.")
    endpoint = (base_url or os.environ.get("OPENAI_BASE_URL") or "https://api.openai.com/v1").rstrip("/")
    size = "1024x1536" if aspect == "9:16" else "1536x1024"
    model = os.environ.get("OPENAI_IMAGE_MODEL", "gpt-image-1-mini").strip() or "gpt-image-1-mini"
    body = json.dumps(
        {
            "model": model,
            "prompt": full_prompt,
            "size": size,
            "n": 1,
        }
    ).encode("utf-8")
    req = urllib.request.Request(
        f"{endpoint}/images/generations",
        data=body,
        headers={
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=180) as resp:
        payload = json.loads(resp.read().decode("utf-8"))
    items = payload.get("data") if isinstance(payload, dict) else None
    first = items[0] if isinstance(items, list) and items else {}
    b64 = first.get("b64_json") if isinstance(first, dict) else None
    if not isinstance(b64, str) or not b64.strip():
        raise RuntimeError("OpenAI images/generations returned no b64_json image payload.")
    out_file = work / "plate_openai.png"
    out_file.write_bytes(base64.b64decode(b64))
    return out_file


def _generate_image_into(
    full_prompt: str,
    aspect: str,
    work: Path,
    *,
    bl_bin: Path,
    runner: Any = None,
    openai_base_url: str | None = None,
    quota_state_path: Path | None = None,
) -> None:
    """Generates one image for ``full_prompt`` into ``work`` (Bailian `bl`, short-circuiting to OpenAI on active 429 cooldown)."""
    if runner is not None:
        runner(full_prompt, aspect, work)
    else:
        bl_error: str | None = None
        has_openai = bool(os.environ.get("OPENAI_API_KEY", "").strip())
        quota_block = active_bailian_quota_block(state_path=quota_state_path)
        if quota_block is not None and has_openai:
            bl_error = str(quota_block.get("detail") or "Bailian quota exhausted (HTTP 429)")
            logging.getLogger("studio_cut").info(
                "Bailian image quota exhausted (%s); short-circuiting straight to OpenAI.",
                bl_error,
            )
        else:
            resolved = bl_bin if bl_bin.is_file() else Path(shutil.which("bl") or "")
            if resolved.is_file():
                proc = subprocess.run(
                    [
                        str(resolved),
                        "image",
                        "generate",
                        "--prompt",
                        full_prompt,
                        "--size",
                        aspect,
                        "--n",
                        "1",
                        "--watermark",
                        "false",
                        "--out-dir",
                        str(work),
                        "--out-prefix",
                        "plate",
                        "--output",
                        "json",
                    ],
                    capture_output=True,
                    text=True,
                    check=False,
                    timeout=240,
                )
                if proc.returncode != 0:
                    raw_err = ((proc.stderr or "") + "\n" + (proc.stdout or "")).strip()
                    record_bailian_quota_exhausted(raw_err, state_path=quota_state_path)
                    tail = raw_err.splitlines()[-3:]
                    bl_error = "bl image generate failed: " + " | ".join(tail)
                else:
                    clear_bailian_quota_state(state_path=quota_state_path)
            else:
                bl_error = "Bailian CLI `bl` is not available on this Mac rig."

        if bl_error is not None:
            if has_openai:
                try:
                    _generate_backdrop_via_openai(
                        full_prompt,
                        aspect,
                        work,
                        base_url=openai_base_url,
                    )
                except Exception as exc:
                    raise RuntimeError(f"{bl_error}; OpenAI image provider failed: {exc}") from exc
            else:
                raise RuntimeError(bl_error)


def generate_backdrop_plate(
    *,
    prompt: str,
    aspect: str,
    plates_dir: Path,
    bl_bin: Path,
    runner: Any = None,
    openai_base_url: str | None = None,
) -> dict[str, Any]:
    """Generates a studio backdrop plate image from ``prompt`` and stores it as PNG."""
    clean_prompt = " ".join(str(prompt or "").split())
    if not clean_prompt:
        raise ValueError("prompt must be a non-empty string")
    if len(clean_prompt) > 600:
        raise ValueError("prompt must be at most 600 characters")
    if aspect not in ASPECT_SIZES:
        raise ValueError(f"aspect must be one of {sorted(ASPECT_SIZES)}")
    plates_dir.mkdir(parents=True, exist_ok=True)
    plate_id = f"plate_{uuid.uuid4().hex[:12]}"
    work = plates_dir / f".{plate_id}_work"
    work.mkdir(parents=True, exist_ok=True)
    try:
        full_prompt = (
            f"{clean_prompt}. Empty studio backdrop for a news presenter, no people, no text, "
            "photographic, shallow depth of field."
        )
        _generate_image_into(full_prompt, aspect, work, bl_bin=bl_bin, runner=runner, openai_base_url=openai_base_url)
        produced = sorted(
            p for p in work.iterdir() if p.suffix.lower() in (".png", ".jpg", ".jpeg", ".webp")
        )
        if not produced:
            raise RuntimeError("bl image generate produced no image file.")
        from PIL import Image

        target = plates_dir / f"{plate_id}.png"
        with Image.open(produced[0]) as img:
            img.convert("RGB").save(target, format="PNG")
            width, height = img.size
        (plates_dir / f"{plate_id}.json").write_text(
            json.dumps({"plate_id": plate_id, "prompt": clean_prompt, "aspect": aspect}),
            encoding="utf-8",
        )
    finally:
        shutil.rmtree(work, ignore_errors=True)
    return {
        "plate_id": plate_id,
        "url": f"/v1/plates/{plate_id}.png",
        "width": width,
        "height": height,
        "prompt": clean_prompt,
    }


def _edit_portrait_via_openai(
    source_img: Path,
    prompt: str,
    work: Path,
    *,
    base_url: str | None = None,
) -> Path:
    """Edits ``source_img`` via OpenAI `/v1/images/edits` (`gpt-image-1`) when Bailian `bl` is unavailable/429."""
    api_key = os.environ.get("OPENAI_API_KEY", "").strip()
    if not api_key:
        raise RuntimeError("OPENAI_API_KEY is not set.")
    endpoint = (base_url or os.environ.get("OPENAI_BASE_URL") or "https://api.openai.com/v1").rstrip("/")
    boundary = f"----AircheckPortraitBoundary{uuid.uuid4().hex}"
    img_bytes = source_img.read_bytes()
    parts: list[bytes] = []
    for k, v in (("model", "gpt-image-1"), ("prompt", prompt), ("n", "1"), ("size", "1024x1536")):
        parts.append(
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"\r\n\r\n{v}\r\n".encode("utf-8")
        )
    parts.append(
        (
            f"--{boundary}\r\n"
            f"Content-Disposition: form-data; name=\"image\"; filename=\"portrait.jpg\"\r\n"
            f"Content-Type: image/jpeg\r\n\r\n"
        ).encode("utf-8")
        + img_bytes
        + b"\r\n"
    )
    parts.append(f"--{boundary}--\r\n".encode("utf-8"))
    body = b"".join(parts)
    req = urllib.request.Request(
        f"{endpoint}/images/edits",
        data=body,
        headers={
            "Authorization": f"Bearer {api_key}",
            "Content-Type": f"multipart/form-data; boundary={boundary}",
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=180) as resp:
        payload = json.loads(resp.read().decode("utf-8"))
    items = payload.get("data") if isinstance(payload, dict) else None
    first = items[0] if isinstance(items, list) and items else {}
    b64 = first.get("b64_json") if isinstance(first, dict) else None
    if not isinstance(b64, str) or not b64.strip():
        raise RuntimeError("OpenAI images/edits returned no b64_json image payload.")
    out_file = work / "portrait_openai.png"
    out_file.write_bytes(base64.b64decode(b64))
    return out_file


def perturb_portrait_image(
    *,
    source_image_bytes: bytes,
    prompt: str,
    aspect: str,
    renders_dir: Path,
    bl_bin: Path,
    runner: Any = None,
    openai_base_url: str | None = None,
    quota_state_path: Path | None = None,
) -> dict[str, Any]:
    """Perturbs an existing presenter portrait (outfit, setting, window, lighting) while preserving identity."""
    clean_prompt = " ".join(str(prompt or "").split())
    if not clean_prompt:
        raise ValueError("prompt must be a non-empty string")
    if len(clean_prompt) > 600:
        raise ValueError("prompt must be at most 600 characters")
    if not source_image_bytes:
        raise ValueError("source_image_bytes must be non-empty")

    from PIL import Image, ImageOps

    renders_dir.mkdir(parents=True, exist_ok=True)
    portrait_id = f"portrait_{uuid.uuid4().hex[:12]}"
    work = renders_dir / f".{portrait_id}_work"
    work.mkdir(parents=True, exist_ok=True)
    try:
        src_jpg = work / "source_portrait.jpg"
        with Image.open(io.BytesIO(source_image_bytes)) as src_im:
            ImageOps.exif_transpose(src_im).convert("RGB").save(src_jpg, format="JPEG", quality=95)

        full_prompt = (
            f"{clean_prompt}. Keep the exact same person, facial features, and camera framing for a talking-head video; "
            "photorealistic studio portrait, natural skin texture, no text or watermarks."
        )
        if runner is not None:
            runner(src_jpg, full_prompt, aspect, work)
        else:
            bl_error: str | None = None
            has_openai = bool(os.environ.get("OPENAI_API_KEY", "").strip())
            quota_block = active_bailian_quota_block(state_path=quota_state_path)
            if quota_block is not None and has_openai:
                bl_error = str(quota_block.get("detail") or "Bailian quota exhausted (HTTP 429)")
            else:
                resolved = bl_bin if bl_bin.is_file() else Path(shutil.which("bl") or "")
                if resolved.is_file():
                    proc = subprocess.run(
                        [
                            str(resolved),
                            "image",
                            "edit",
                            "--image",
                            str(src_jpg),
                            "--prompt",
                            full_prompt,
                            "--watermark",
                            "false",
                            "--out-dir",
                            str(work),
                            "--out-prefix",
                            "edited",
                            "--output",
                            "json",
                        ],
                        capture_output=True,
                        text=True,
                        check=False,
                        timeout=240,
                    )
                    if proc.returncode != 0:
                        raw_err = ((proc.stderr or "") + "\n" + (proc.stdout or "")).strip()
                        record_bailian_quota_exhausted(raw_err, state_path=quota_state_path)
                        tail = raw_err.splitlines()[-3:]
                        bl_error = "bl image edit failed: " + " | ".join(tail)
                    else:
                        clear_bailian_quota_state(state_path=quota_state_path)
                else:
                    bl_error = "Bailian CLI `bl` is not available on this Mac rig."

            if bl_error is not None:
                if has_openai:
                    try:
                        _edit_portrait_via_openai(src_jpg, full_prompt, work, base_url=openai_base_url)
                    except Exception as exc:
                        raise RuntimeError(f"{bl_error}; OpenAI portrait edit failed: {exc}") from exc
                else:
                    raise RuntimeError(bl_error)

        produced = sorted(
            p
            for p in work.iterdir()
            if p.name != "source_portrait.jpg" and p.suffix.lower() in (".png", ".jpg", ".jpeg", ".webp")
        )
        if not produced:
            raise RuntimeError("Portrait perturbation produced no edited image file.")
        target = renders_dir / f"{portrait_id}.jpg"
        with Image.open(produced[0]) as out_im:
            rgb = ImageOps.exif_transpose(out_im).convert("RGB")
            rgb.save(target, format="JPEG", quality=94, subsampling=0)
            width, height = rgb.size
    finally:
        shutil.rmtree(work, ignore_errors=True)

    return {
        "portrait_id": portrait_id,
        "url": f"/v1/renders/{portrait_id}.jpg",
        "width": width,
        "height": height,
        "prompt": clean_prompt,
    }


# ---------------------------------------------------------------------------
# Composition
# ---------------------------------------------------------------------------


def _truncate_words(text: str, max_chars: int) -> str:
    clean = " ".join(str(text or "").split())
    if len(clean) <= max_chars:
        return clean
    cut = clean[: max(1, max_chars - 1)]
    if " " in cut:
        cut = cut.rsplit(" ", 1)[0]
    return cut.rstrip(".,;:!?-") + "…"


def _wrap(text: str, max_chars: int) -> list[str]:
    lines: list[str] = []
    cur = ""
    for word in text.split():
        cand = f"{cur} {word}".strip()
        if len(cand) <= max_chars:
            cur = cand
        else:
            if cur:
                lines.append(cur)
            cur = word
    if cur:
        lines.append(cur)
    return lines


def _breaking_palette(style: str) -> tuple[str, tuple[int, int, int, int] | None, tuple[int, int, int, int], tuple[int, int, int, int]]:
    s = str(style or "breaking").strip().lower()
    if s == "developing":
        return ("DEVELOPING", (255, 184, 0, 255), (0, 0, 0, 255), (255, 184, 0, 255))
    if s == "exclusive":
        return ("EXCLUSIVE", (255, 255, 255, 255), (0, 0, 0, 255), (255, 255, 255, 255))
    if s == "alert_stat":
        return ("DATA ALERT", (215, 25, 33, 255), (255, 255, 255, 255), (255, 184, 0, 255))
    if s == "clean":
        return ("", None, (235, 235, 239, 255), (142, 142, 150, 255))
    return ("BREAKING NEWS", (215, 25, 33, 255), (255, 255, 255, 255), (215, 25, 33, 255))


def _load_ttf_font(candidates: Sequence[Path], size_px: int, *, weight: int | None = None) -> Any:
    from PIL import ImageFont

    size = max(12, int(size_px))
    for cand in candidates:
        if not cand.is_file():
            continue
        try:
            font = ImageFont.truetype(str(cand), size)
            if weight is not None and hasattr(font, "get_variation_axes") and hasattr(font, "set_variation_by_axes"):
                try:
                    axes = font.get_variation_axes() or []
                    if axes:
                        axis_vals: list[float] = []
                        has_weight = False
                        for ax in axes:
                            name = ax.get("name", b"")
                            name_s = name.decode("utf-8", errors="ignore") if isinstance(name, bytes) else str(name)
                            if name_s.lower() == "weight":
                                lo = float(ax.get("minimum", 100))
                                hi = float(ax.get("maximum", 900))
                                axis_vals.append(max(lo, min(hi, float(weight))))
                                has_weight = True
                            else:
                                axis_vals.append(float(ax.get("default", ax.get("minimum", 0))))
                        if has_weight:
                            font.set_variation_by_axes(axis_vals)
                except Exception:
                    pass
            return font
        except Exception:
            continue
    try:
        return ImageFont.load_default(size=size)
    except TypeError:
        return ImageFont.load_default()


def _fonts(size_scale: float) -> tuple[Any, Any, Any]:
    repo_root = Path(__file__).resolve().parents[2]
    font_dir = repo_root / "app" / "src" / "main" / "res" / "font"
    sans_candidates = (
        font_dir / "jost.ttf",
        font_dir / "inter.ttf",
        font_dir / "space_grotesk.ttf",
        Path("/System/Library/Fonts/HelveticaNeue.ttc"),
        Path("/System/Library/Fonts/Supplemental/Arial.ttf"),
    )
    body_candidates = (
        font_dir / "inter.ttf",
        font_dir / "jost.ttf",
        font_dir / "space_grotesk.ttf",
        Path("/System/Library/Fonts/HelveticaNeue.ttc"),
        Path("/System/Library/Fonts/Supplemental/Arial.ttf"),
    )
    mono_candidates = (
        font_dir / "jetbrains_mono_var.ttf",
        font_dir / "jetbrains_mono.ttf",
        Path("/System/Library/Fonts/SFNSMono.ttf"),
        *body_candidates,
    )
    return (
        _load_ttf_font(sans_candidates, int(36 * size_scale), weight=650),
        _load_ttf_font(body_candidates, int(25 * size_scale), weight=500),
        _load_ttf_font(mono_candidates, int(20 * size_scale), weight=600),
    )


def _between(windows: Sequence[tuple[float, float]]) -> str:
    return "+".join(f"between(t,{s:.3f},{e:.3f})" for s, e in windows)


_DICT_WORDS: set[str] | None = None


def _visible_words_in_image(path: Path) -> list[str]:
    """Words (5+ letters: dictionary words or ALL-CAPS signage) that macOS Vision OCR reads; [] if no OCR.

    Used to reject generated b-roll stills that contain headline-style text. Screen glyphs and fake code
    rarely form dictionary words, so they pass.
    """
    global _DICT_WORDS
    try:
        import Vision  # pyobjc-framework-Vision
        from Foundation import NSURL
    except Exception:
        return []
    if _DICT_WORDS is None:
        dict_path = Path("/usr/share/dict/words")
        _DICT_WORDS = (
            {w.strip().lower() for w in dict_path.read_text(errors="ignore").split() if len(w.strip()) >= 5}
            if dict_path.is_file()
            else set()
        )
    req = Vision.VNRecognizeTextRequest.alloc().init()
    handler = Vision.VNImageRequestHandler.alloc().initWithURL_options_(NSURL.fileURLWithPath_(str(path)), None)
    handler.performRequests_error_([req], None)
    found: list[str] = []
    for obs in req.results() or []:
        cand = obs.topCandidates_(1)[0]
        if cand.confidence() < 0.5:
            continue
        for tok in re.findall(r"[A-Za-z]{5,}", str(cand.string())):
            # Dictionary words, or sign-style ALL-CAPS tokens (image models misspell headlines).
            if tok.lower() in _DICT_WORDS or tok.isupper():
                found.append(tok)
    return found



def generate_broll_images(
    prompts: list[str],
    aspect: str,
    cache_dir: Path,
    *,
    bl_bin: Path,
    runner: Any = None,
) -> dict[str, Path]:
    """One photoreal b-roll still per shot prompt, cached by prompt so re-cuts don't regenerate."""
    import hashlib
    from concurrent.futures import ThreadPoolExecutor

    from PIL import Image

    cache_dir.mkdir(parents=True, exist_ok=True)

    def visual_only(prompt: str) -> str:
        # Outline shot prompts sometimes say "talking head explaining X"; b-roll must never show a
        # presenter, so drop presenter/speech words and keep the subject.
        cleaned = re.sub(
            r"\b(talking[- ]head|presenter|anchor(?:man|woman)?|host|newscaster|reporter|spokesperson|"
            r"person|man|woman|someone|explain(?:s|ing)?|talk(?:s|ing)?|speak(?:s|ing)?|"
            r"say(?:s|ing)?|describ(?:es|ing))\b",
            " ",
            prompt,
            flags=re.IGNORECASE,
        )
        cleaned = re.sub(r"\s+", " ", cleaned).strip(" ,.-")
        return cleaned or prompt

    def one(prompt: str) -> tuple[str, Path]:
        visual = visual_only(prompt)
        key = hashlib.sha1(f"{aspect}|{visual}".encode("utf-8")).hexdigest()[:16]
        target = cache_dir / f"broll_{key}.png"
        if target.is_file():
            return prompt, target
        work = cache_dir / f".work_{key}_{uuid.uuid4().hex[:6]}"
        work.mkdir(parents=True, exist_ok=True)
        try:
            full_prompt = (
                f"{visual}. Photorealistic documentary cutaway photograph, cinematic lighting. "
                "Not a TV studio or newsroom; no news presenter, anchor or anyone facing the camera; "
                "no words, letters, signage, titles, captions, logos or watermark anywhere in the image."
            )
            # Self-check: regenerate (up to 3 tries) when OCR reads real words in the still; keep the
            # attempt with the fewest words if every try has some.
            best: tuple[int, Path] | None = None
            for attempt in range(3):
                attempt_dir = work / f"try{attempt}"
                attempt_dir.mkdir()
                if attempt > 0 and runner is None and os.environ.get("OPENAI_API_KEY", "").strip():
                    # Bailian drew words into the first still; OpenAI follows "no text" more reliably.
                    _generate_backdrop_via_openai(full_prompt, aspect, attempt_dir)
                else:
                    _generate_image_into(full_prompt, aspect, attempt_dir, bl_bin=bl_bin, runner=runner)
                produced = sorted(
                    p for p in attempt_dir.iterdir() if p.suffix.lower() in (".png", ".jpg", ".jpeg", ".webp")
                )
                if not produced:
                    raise RuntimeError(f"No b-roll image was produced for: {prompt[:80]}")
                words = _visible_words_in_image(produced[0])
                if best is None or len(words) < best[0]:
                    best = (len(words), produced[0])
                if not words:
                    break
            assert best is not None
            with Image.open(best[1]) as img:
                img.convert("RGB").save(target, format="PNG")
        finally:
            shutil.rmtree(work, ignore_errors=True)
        return prompt, target

    unique = list(dict.fromkeys(p for p in prompts if p.strip()))
    with ThreadPoolExecutor(max_workers=4) as pool:
        return dict(pool.map(one, unique))


def compose_studio_cut(
    *,
    src_mp4: Path,
    out_mp4: Path,
    work_dir: Path,
    clauses: list[Any],
    overlays: list[Any],
    options: StudioRenderOptions,
    plates_dir: Path,
    probe_duration_ms: Any,
    bl_bin: Path | None = None,
    image_runner: Any = None,
    edit_ranges: Sequence[tuple[int, int]] | None = None,
    broll_segments: list[dict[str, Any]] | None = None,
    words: Sequence[Mapping[str, Any]] | None = None,
) -> dict[str, Any]:
    """Composes the studio cut.

    edit_ranges: kept talking-head source ranges after trim/split (None = keep everything).
    broll_segments: timed cutaways from parse_broll_segments; when given they replace the
    per-clause segment_mode tags.
    """
    from PIL import Image, ImageDraw, ImageOps

    work_dir.mkdir(parents=True, exist_ok=True)
    src_w, src_h = _probe_video_dims(src_mp4)
    size_map = ASPECT_SIZES_1080P if (max(src_w, src_h) >= 1920 or min(src_w, src_h) >= 1080) else ASPECT_SIZES
    width, height = size_map[options.aspect]
    scale = min(width, height) / 720.0
    f_title, f_body, f_tag = _fonts(scale)
    total_ms = max(1000, int(probe_duration_ms(src_mp4)))

    source_total_ms = total_ms
    silence_gaps: list[tuple[int, int]] = []
    if options.strip_silence:
        silence_gaps = detect_silence_gaps(src_mp4, total_ms)
    edit_gaps = complement_ranges(edit_ranges, total_ms) if edit_ranges else []
    # Every removed range (trimmed/split-out video and silent pauses) in source time; all clause,
    # caption and B-roll windows are remapped onto the edited timeline through these gaps.
    gaps: list[tuple[int, int]] = merge_ranges(list(silence_gaps) + list(edit_gaps))
    source = src_mp4
    if gaps:
        kept = keep_segments(total_ms, gaps)
        if not kept:
            raise ValueError("Trim and silence removal leave no video.")
        stripped = work_dir / "edited_source.mp4"
        _strip_silence(src_mp4, stripped, kept)
        source = stripped
        total_ms = max(1, int(probe_duration_ms(stripped)))

    def remapped_window(item: dict[str, Any]) -> tuple[int, int] | None:
        start = remap_ms(max(0, int(item.get("start_ms") or 0)), gaps)
        end = min(total_ms, remap_ms(int(item.get("end_ms") or total_ms), gaps))
        return (start, end) if end > start else None

    total_s = max(1.0, total_ms / 1000.0)
    spoken_clauses = [c for c in clauses if isinstance(c, dict)]
    if broll_segments is not None:
        # Timed segments replace per-sentence tags: every sentence stays talking head (captions,
        # punch-ins) and each segment is its own cutaway window.
        segment_items: list[dict[str, Any]] = []
        for seg in broll_segments:
            item = dict(seg)
            if not str(item.get("b_roll_prompt") or item.get("broll_caption") or "").strip():
                # No prompt given: describe the line being spoken where the cutaway starts.
                under = next(
                    (
                        c for c in spoken_clauses
                        if int(c.get("start_ms") or 0) <= item["start_ms"] < int(c.get("end_ms") or 0)
                    ),
                    None,
                )
                if under is not None:
                    item["broll_caption"] = str(under.get("spoken_text") or "").strip()
            segment_items.append(item)
        clause_dicts = [dict(c, segment_mode="TALKING_HEAD") for c in spoken_clauses] + segment_items
    else:
        clause_dicts = spoken_clauses
    valid_overlays = [
        o for o in overlays
        if isinstance(o, dict)
        and (str(o.get("headline") or "").strip() or str(o.get("subline") or "").strip() or str(o.get("callout_stat") or "").strip())
    ]
    lower_overlays = [o for o in valid_overlays if str(o.get("kind") or "LOWER_THIRD").upper() != "QUOTE_BRIEF"]
    quote_overlays = [o for o in valid_overlays if str(o.get("kind") or "").upper() == "QUOTE_BRIEF"]
    # Render the configured lower-third title bar when enabled and no explicit LOWER_THIRD card is attached.
    if options.show_lower_third and not lower_overlays and options.chyron_headline:
        desk_sub = options.chyron_subline or (
            options.corner_bug_text.upper() if options.corner_bug_text.upper() != "LIVE" else "AIRCHECK DESK"
        )
        lower_overlays = [
            {
                "kind": "LOWER_THIRD",
                "headline": options.chyron_headline,
                "subline": desk_sub,
                "callout_stat": "",
                "duration_sec": max(4, int(round(total_s))),
                "breaking_style": options.breaking_style,
            }
        ]
    has_lower_third = bool(lower_overlays)

    # (path, start_s, end_s, is_video, transition, transition_sec)
    broll_layers: list[tuple[Path, float, float, bool, str, float]] = []
    # (path, start_s, end_s, x, y) — cropped RGBA overlay PNGs decoded once with eof_action=repeat.
    timed_pngs: list[tuple[Path, float, float, int, int]] = []

    def _save_cropped_overlay(img_obj: Any, png_out: Path) -> tuple[Path, int, int]:
        bbox = img_obj.getbbox()
        if bbox is None:
            img_obj.save(png_out)
            return png_out, 0, 0
        x0 = max(0, bbox[0] - 2)
        y0 = max(0, bbox[1] - 2)
        x1 = min(img_obj.width, bbox[2] + 2)
        y1 = min(img_obj.height, bbox[3] + 2)
        img_obj.crop((x0, y0, x1, y1)).save(png_out)
        return png_out, x0, y0
    pip_windows: list[tuple[float, float]] = []
    split_windows: list[tuple[float, float]] = []
    black_dip_windows: list[tuple[float, float]] = []
    broll_count = 0
    transition_count = 0
    caption_count = 0
    overlay_count = 0
    punch_windows: list[tuple[float, float]] = []
    talking_head_seen = 0

    _, _, _, base_accent = _breaking_palette(options.breaking_style)
    custom_accent = _hex_to_rgba(options.look.accent_hex)
    has_custom_accent = custom_accent is not None and options.look.accent_hex.upper() != DEFAULT_ACCENT_HEX
    active_accent = custom_accent if (has_custom_accent and options.breaking_style != "clean") else base_accent
    default_framing = options.broll_framing if options.broll_framing in BROLL_FRAMING_VALUES else "pip"

    # Compute BOTH PiP and Split presenter geometry so individual clauses can mix layouts cleanly.
    if width < height:
        split_w, split_h = width, height - (height // 2)
        split_h -= split_h % 2
        split_x, split_y = 0, height - split_h
        pip_w = int(round(236 * scale))
        pip_h = int(round(316 * scale))
        pip_w -= pip_w % 2
        pip_h -= pip_h % 2
        pip_x, pip_y = width - pip_w - int(round(36 * scale)), int(round(56 * scale))
    else:
        split_w, split_h = width - (width // 2), height
        split_w -= split_w % 2
        split_x, split_y = width - split_w, 0
        pip_w = int(round(320 * scale))
        pip_h = int(round(220 * scale))
        pip_w -= pip_w % 2
        pip_h -= pip_h % 2
        pip_x, pip_y = width - pip_w - int(round(40 * scale)), int(round(36 * scale))

    # Resolve any custom user-supplied B-roll photo/video per clause before generating missing stills.
    custom_media_by_idx: dict[int, tuple[Path, bool]] = {}
    for idx, it in enumerate(clause_dicts):
        if str(it.get("segment_mode") or "").upper() != "BROLL_CUTAWAY":
            continue
        raw_b64 = str(it.get("broll_media_base64") or "").strip()
        raw_ext = str(it.get("broll_media_ext") or "").strip().lower().lstrip(".")
        raw_mid = str(it.get("broll_media_id") or "").strip()
        raw_url = str(it.get("broll_url") or it.get("bRollUrl") or "").strip()
        if raw_b64:
            ext_use = raw_ext if raw_ext in ALLOWED_BROLL_MEDIA_EXTS else "jpg"
            decoded = base64.b64decode(raw_b64)
            custom_file = work_dir / f"custom_broll_{idx}.{ext_use}"
            custom_file.write_bytes(decoded)
            custom_media_by_idx[idx] = (custom_file, ext_use in ALLOWED_BROLL_VIDEO_EXTS)
        elif raw_mid:
            resolved = broll_media_path(plates_dir, raw_mid)
            if resolved is not None:
                is_vid = resolved.suffix.lower().lstrip(".") in ALLOWED_BROLL_VIDEO_EXTS
                custom_media_by_idx[idx] = (resolved, is_vid)
        elif raw_url:
            resolved = resolve_broll_media_ref(plates_dir, raw_url)
            if resolved is not None:
                is_vid = resolved.suffix.lower().lstrip(".") in ALLOWED_BROLL_VIDEO_EXTS
                custom_media_by_idx[idx] = (resolved, is_vid)

    broll_prompts = [
        str(it.get("b_roll_prompt") or it.get("broll_caption") or it.get("spoken_text") or "").strip()
        for idx, it in enumerate(clause_dicts)
        if str(it.get("segment_mode") or "").upper() == "BROLL_CUTAWAY"
        and idx not in custom_media_by_idx
    ]
    broll_images: dict[str, Path] = {}
    if broll_prompts:
        if bl_bin is None and image_runner is None:
            raise RuntimeError("B-roll needs an image generator, but none is configured on the rig.")
        broll_images = generate_broll_images(
            broll_prompts, options.aspect, plates_dir / "broll_cache",
            bl_bin=bl_bin or Path("bl"), runner=image_runner,
        )

    def _render_caption_png(lines_in: list[str], png_out: Path) -> tuple[Path, int, int]:
        img = Image.new("RGBA", (width, height), (0, 0, 0, 0))
        draw = ImageDraw.Draw(img)
        line_h = int(36 * scale)
        band_h = line_h * len(lines_in) + int(24 * scale)
        bottom_pad = int(height * (0.225 if has_lower_third else 0.06))
        top = height - band_h - bottom_pad
        left = int(width * 0.045)
        draw.rounded_rectangle(
            [(left, top), (width - left, top + band_h)],
            radius=int(8 * scale),
            fill=(8, 9, 12, 224),
            outline=(60, 62, 72, 240),
            width=2,
        )
        draw.rectangle([(left, top), (left + int(5 * scale), top + band_h)], fill=active_accent)
        for li, line in enumerate(lines_in):
            draw.text((left + int(20 * scale), top + int(12 * scale) + li * line_h), line, font=f_body, fill=(235, 235, 239, 255))
        return _save_cropped_overlay(img, png_out)

    norm_caption_words: list[tuple[str, float, float]] = []
    if options.captions and words:
        for w in words:
            if not isinstance(w, Mapping):
                continue
            w_txt = str(w.get("word") or "").strip()
            if not w_txt:
                continue
            raw_s = w.get("startMs") if w.get("startMs") is not None else w.get("start_ms")
            raw_e = w.get("endMs") if w.get("endMs") is not None else w.get("end_ms")
            if raw_s is None:
                continue
            s_ms = remap_ms(max(0, int(raw_s)), gaps)
            e_ms = min(total_ms, remap_ms(max(int(raw_s), int(raw_e if raw_e is not None else raw_s)), gaps))
            if e_ms <= s_ms:
                e_ms = min(total_ms, s_ms + 120)
            if e_ms > s_ms:
                norm_caption_words.append((w_txt, s_ms / 1000.0, e_ms / 1000.0))

    caption_chars = max(16, int(34 * width / max(1.0, 720.0 * scale)))
    if options.captions and norm_caption_words:
        # Word-aligned broadcast caption phrases across the entire timeline (including B-roll cutaways).
        phrases: list[tuple[list[str], float, float]] = []
        cur_words: list[str] = []
        p_start = 0.0
        p_end = 0.0
        for w_txt, ws, we in norm_caption_words:
            gap_break = bool(cur_words) and (ws - p_end) >= 0.45
            cand_text = " ".join(cur_words + [w_txt])
            too_long = bool(cur_words) and (len(cur_words) >= 6 or len(cand_text) > caption_chars * 2)
            if gap_break or too_long:
                phrases.append((_wrap(" ".join(cur_words), caption_chars), p_start, max(p_start + 0.12, p_end)))
                cur_words = []
            if not cur_words:
                p_start = ws
            cur_words.append(w_txt)
            p_end = max(p_end, we)
            if w_txt[-1:] in ".!?;:" and len(cur_words) >= 3:
                phrases.append((_wrap(" ".join(cur_words), caption_chars), p_start, max(p_start + 0.12, p_end)))
                cur_words = []
        if cur_words:
            phrases.append((_wrap(" ".join(cur_words), caption_chars), p_start, max(p_start + 0.12, p_end)))
        for pi, (p_lines, ps, pe) in enumerate(phrases):
            if not p_lines:
                continue
            next_ps = phrases[pi + 1][1] if pi + 1 < len(phrases) else total_s
            eff_end = min(total_s, max(pe, min(next_ps, pe + 0.25)))
            if eff_end <= ps:
                continue
            png = work_dir / f"caption_w_{pi}.png"
            saved_png, ox, oy = _render_caption_png(p_lines, png)
            timed_pngs.append((saved_png, ps, eff_end, ox, oy))
            caption_count += 1

    for idx, item in enumerate(clause_dicts):
        window = remapped_window(item)
        if window is None:
            continue
        start_s, end_s = window[0] / 1000.0, window[1] / 1000.0
        mode = str(item.get("segment_mode") or "TALKING_HEAD").upper()
        raw_trans = str(item.get("transition") or item.get("transition_type") or "").strip().lower()
        clause_trans = raw_trans if raw_trans in TRANSITION_VALUES else options.default_transition
        try:
            trans_ms = int(item.get("transition_duration_ms") or 350)
        except (TypeError, ValueError):
            trans_ms = 350
        trans_ms = max(150, min(900, trans_ms))
        dur_s = min(trans_ms / 1000.0, max(0.12, (end_s - start_s) * 0.38))

        if mode == "BROLL_CUTAWAY":
            raw_clause_framing = str(item.get("broll_framing") or "").strip().lower()
            clause_framing = raw_clause_framing if raw_clause_framing in BROLL_FRAMING_VALUES else default_framing
            custom_entry = custom_media_by_idx.get(idx)
            if custom_entry is not None and custom_entry[1]:
                # Custom user video cutaway!
                broll_layers.append((custom_entry[0], start_s, end_s, True, clause_trans, dur_s))
            else:
                if custom_entry is not None:
                    src_img_path = custom_entry[0]
                else:
                    shot_prompt = str(item.get("b_roll_prompt") or item.get("broll_caption") or item.get("spoken_text") or "").strip()
                    src_img_path = broll_images[shot_prompt]
                png = work_dir / f"broll_plate_{idx}.png"
                with Image.open(src_img_path) as still:
                    img = ImageOps.fit(still.convert("RGBA"), (width, height), method=Image.LANCZOS)
                draw = ImageDraw.Draw(img)
                if clause_framing == "pip":
                    draw.rounded_rectangle(
                        [(pip_x - 3, pip_y - 3), (pip_x + pip_w + 3, pip_y + pip_h + 3)],
                        radius=int(10 * scale),
                        fill=(0, 0, 0, 0),
                        outline=active_accent,
                        width=3,
                    )
                elif clause_framing == "split":
                    if width < height:
                        draw.rectangle([(0, split_y - 3), (width, split_y)], fill=active_accent)
                    else:
                        draw.rectangle([(split_x - 3, 0), (split_x, height)], fill=active_accent)
                img.save(png)
                broll_layers.append((png, start_s, end_s, False, clause_trans, dur_s))

            if clause_framing == "pip":
                pip_windows.append((start_s, end_s))
            elif clause_framing == "split":
                split_windows.append((start_s, end_s))
            if clause_trans != "cut":
                transition_count += 1
                if clause_trans == "fadeblack":
                    black_dip_windows.append((max(0.0, start_s - 0.06), min(total_s, start_s + 0.08)))
            broll_count += 1
        else:
            if idx > 0 and clause_trans == "fadeblack":
                black_dip_windows.append((max(0.0, start_s - 0.06), min(total_s, start_s + 0.08)))
                transition_count += 1
            if options.punch_in and talking_head_seen % 2 == 1:
                punch_windows.append((start_s, end_s))
            talking_head_seen += 1

        if options.captions and not norm_caption_words and mode != "BROLL_CUTAWAY":
            spoken = str(item.get("spoken_text") or "").strip()
            if spoken:
                all_lines = _wrap(spoken, caption_chars)
                # Paginate into <=2-line cards across [start_s, end_s] so zero opening words are ever dropped.
                pages = [all_lines[i : i + 2] for i in range(0, len(all_lines), 2)]
                word_counts = [max(1, sum(len(ln.split()) for ln in pg)) for pg in pages]
                total_wc = sum(word_counts)
                cursor_s = start_s
                span_s = max(0.05, end_s - start_s)
                for pi, (pg, wc) in enumerate(zip(pages, word_counts)):
                    pg_end = end_s if pi == len(pages) - 1 else cursor_s + span_s * (wc / total_wc)
                    png = work_dir / f"caption_{idx}_{pi}.png"
                    saved_png, ox, oy = _render_caption_png(pg, png)
                    timed_pngs.append((saved_png, cursor_s, max(cursor_s + 0.05, pg_end), ox, oy))
                    cursor_s = pg_end
                    caption_count += 1

    # Top-left LIVE / News Logo Bug
    should_draw_bug = (
        options.show_brand_bug is True
        or (options.show_brand_bug is None and options.breaking_style != "clean" and bool(valid_overlays or options.chyron_headline))
    )
    if should_draw_bug:
        live_png = work_dir / "live_bug.png"
        img = Image.new("RGBA", (width, height), (0, 0, 0, 0))
        draw = ImageDraw.Draw(img)
        bug_x = int(width * 0.045)
        bug_y = int(height * 0.042)
        bug_h = int(38 * scale)
        desk_label = options.corner_bug_text.upper() if options.corner_bug_text.upper() != "LIVE" else "AIRCHECK DESK"
        if options.breaking_style != "clean":
            live_w = int(106 * scale)
            bug_bg = active_accent if has_custom_accent else (215, 25, 33, 248)
            bug_fg = _contrast_fg(bug_bg)
            draw.rounded_rectangle([(bug_x, bug_y), (bug_x + live_w, bug_y + bug_h)], radius=int(6 * scale), fill=bug_bg)
            dot_r = int(5 * scale)
            dot_cy = bug_y + bug_h // 2
            draw.ellipse([(bug_x + int(14 * scale) - dot_r, dot_cy - dot_r), (bug_x + int(14 * scale) + dot_r, dot_cy + dot_r)], fill=bug_fg)
            draw.text((bug_x + int(26 * scale), bug_y + int(8 * scale)), "LIVE", font=f_tag, fill=bug_fg)
            desk_x = bug_x + live_w + int(8 * scale)
        else:
            desk_x = bug_x
        desk_w = int((len(desk_label) * 12.5 + 28) * scale)
        draw.rounded_rectangle(
            [(desk_x, bug_y), (desk_x + desk_w, bug_y + bug_h)],
            radius=int(6 * scale),
            fill=(10, 12, 16, 232),
            outline=(54, 56, 66, 240),
            width=1,
        )
        draw.text((desk_x + int(14 * scale), bug_y + int(8 * scale)), desk_label, font=f_tag, fill=(235, 235, 239, 255))
        saved_live, ox, oy = _save_cropped_overlay(img, live_png)
        timed_pngs.append((saved_live, 0.0, total_s, ox, oy))

    # Upper-left QUOTE_BRIEF cards (non-overlapping with LIVE bug, top-right PiP, and lower-third)
    for idx, ovl in enumerate(quote_overlays):
        headline = _truncate_words(str(ovl.get("headline") or ""), 38)
        subline = _truncate_words(str(ovl.get("subline") or ""), 54)
        stat = _truncate_words(str(ovl.get("callout_stat") or ""), 22)
        dur_sec = max(2, min(20, int(ovl.get("duration_sec") or 5)))
        ovl_style = str(ovl.get("breaking_style") or options.breaking_style or "breaking")
        _, _, _, ovl_accent = _breaking_palette(ovl_style)
        if has_custom_accent and custom_accent is not None and ovl_style != "clean":
            ovl_accent = custom_accent
        slot_span = total_s / max(1, len(quote_overlays))
        start_s = min(idx * slot_span + 0.35, max(0.0, total_s - 0.5))
        end_s = min(total_s, min((idx + 1) * slot_span, start_s + float(dur_sec)))
        png = work_dir / f"quote_ovl_{idx}.png"
        img = Image.new("RGBA", (width, height), (0, 0, 0, 0))
        draw = ImageDraw.Draw(img)
        left = int(width * 0.045)
        right = int(width * (0.58 if width < height else 0.50))
        top = int(height * 0.095)
        h_lines = _wrap(headline, 23)[:2] if headline else []
        s_lines = _wrap(subline, 28)[:2] if subline else []
        sub_y = top + int(46 * scale) + len(h_lines) * int(32 * scale) + int(4 * scale)
        card_h = max(int(148 * scale), (sub_y - top) + len(s_lines) * int(26 * scale) + int(16 * scale))
        draw.rounded_rectangle(
            [(left, top), (right, top + card_h)],
            radius=int(8 * scale),
            fill=(10, 12, 18, 238),
            outline=(64, 66, 78, 245),
            width=2,
        )
        draw.rectangle([(left, top), (left + int(5 * scale), top + card_h)], fill=ovl_accent)
        kicker_txt = f"QUOTE CARD · {stat.upper()}" if stat else "QUOTE CARD"
        draw.text((left + int(18 * scale), top + int(14 * scale)), kicker_txt, font=f_tag, fill=ovl_accent)
        for li, h_line in enumerate(h_lines):
            draw.text(
                (left + int(18 * scale), top + int(44 * scale) + li * int(32 * scale)),
                h_line,
                font=f_body,
                fill=(255, 255, 255, 255),
            )
        for li, s_line in enumerate(s_lines):
            draw.text(
                (left + int(18 * scale), sub_y + li * int(26 * scale)),
                s_line,
                font=f_tag,
                fill=(176, 180, 192, 255),
            )
        saved_q, ox, oy = _save_cropped_overlay(img, png)
        timed_pngs.append((saved_q, start_s, max(start_s + 0.25, end_s), ox, oy))
        overlay_count += 1

    # Lower-third LOWER_THIRD / STAT_CALLOUT chyrons with Breaking News Style Kicker Chips
    for idx, ovl in enumerate(lower_overlays):
        headline = _truncate_words(str(ovl.get("headline") or ""), 44).upper()
        subline = _truncate_words(str(ovl.get("subline") or ""), 76)
        stat = _truncate_words(str(ovl.get("callout_stat") or ""), 24)
        dur_sec = max(2, min(30, int(ovl.get("duration_sec") or 5)))
        ovl_style = str(ovl.get("breaking_style") or options.breaking_style or "breaking")
        kicker_lbl, kicker_bg, kicker_fg, ovl_accent = _breaking_palette(ovl_style)
        if has_custom_accent and custom_accent is not None and ovl_style != "clean":
            ovl_accent = custom_accent
            if kicker_bg is not None:
                kicker_bg = custom_accent
                kicker_fg = _contrast_fg(custom_accent)
        slot_span = total_s / max(1, len(lower_overlays))
        start_s = idx * slot_span
        end_s = min(total_s, max(start_s + float(dur_sec), min((idx + 1) * slot_span, start_s + float(dur_sec) + 2.0)))
        if len(lower_overlays) == 1:
            start_s, end_s = 0.0, total_s
        png = work_dir / f"saved_ovl_{idx}.png"
        img = Image.new("RGBA", (width, height), (0, 0, 0, 0))
        draw = ImageDraw.Draw(img)
        left = int(width * 0.045)
        right = width - left
        max_text_w = max(int(120 * scale), (right - left) - int(44 * scale))

        def _fit_headline_lines(txt: str, font_obj: Any) -> list[str]:
            if not txt:
                return []
            words_h = txt.split()
            lines_out: list[str] = []
            cur = ""
            for w in words_h:
                cand = f"{cur} {w}".strip() if cur else w
                if draw.textlength(cand, font=font_obj) <= max_text_w or not cur:
                    cur = cand
                else:
                    lines_out.append(cur)
                    cur = w
            if cur:
                lines_out.append(cur)
            return lines_out

        h_font = f_title
        h_lines = _fit_headline_lines(headline, h_font)
        if len(h_lines) > 2 or any(draw.textlength(ln, font=h_font) > max_text_w for ln in h_lines):
            h_font = f_body
            h_lines = _fit_headline_lines(headline, h_font)[:2]
        h_line_h = int((42 if h_font is f_title else 32) * scale)
        sub_text = subline or (stat.upper() if stat and kicker_bg is None else "")
        sub_lines = _fit_headline_lines(sub_text, f_tag)[:2] if sub_text else []
        sub_line_h = int(26 * scale)
        sub_block_h = (len(sub_lines) * sub_line_h + int(16 * scale)) if sub_lines else int(14 * scale)
        deck_h = max(int(118 * scale), int(28 * scale) + len(h_lines) * h_line_h + sub_block_h)
        deck_bottom = height - int(height * 0.042)
        deck_top = deck_bottom - deck_h
        if kicker_bg is not None and kicker_lbl:
            show_stat = bool(stat) and stat.upper() not in kicker_lbl.upper()
            full_kicker = f"{kicker_lbl} · {stat.upper()}" if show_stat else kicker_lbl
            kw = min(right - left, int(draw.textlength(full_kicker, font=f_tag) + 46 * scale))
            kh = int(34 * scale)
            ky = deck_top - kh
            draw.rounded_rectangle([(left, ky), (left + kw, deck_top + int(4 * scale))], radius=int(6 * scale), fill=kicker_bg)
            dot_r = int(4 * scale)
            dot_cy = ky + kh // 2
            draw.ellipse([(left + int(14 * scale) - dot_r, dot_cy - dot_r), (left + int(14 * scale) + dot_r, dot_cy + dot_r)], fill=kicker_fg)
            draw.text((left + int(26 * scale), ky + int(6 * scale)), full_kicker, font=f_tag, fill=kicker_fg)
        draw.rounded_rectangle(
            [(left, deck_top), (right, deck_bottom)],
            radius=int(8 * scale),
            fill=(9, 11, 16, 242),
            outline=(56, 60, 72, 245),
            width=2,
        )
        draw.rectangle([(left, deck_top), (left + int(7 * scale), deck_bottom)], fill=ovl_accent)
        for li, h_line in enumerate(h_lines):
            draw.text((left + int(22 * scale), deck_top + int(16 * scale) + li * h_line_h), h_line, font=h_font, fill=(255, 255, 255, 255))
        if sub_lines:
            sub_y = deck_top + int(20 * scale) + max(1, len(h_lines)) * h_line_h
            sub_fill = ovl_accent if ovl_style != "clean" else (188, 192, 204, 255)
            for si, s_line in enumerate(sub_lines):
                draw.text((left + int(22 * scale), sub_y + si * sub_line_h), s_line, font=f_tag, fill=sub_fill)
        saved_q, ox, oy = _save_cropped_overlay(img, png)
        timed_pngs.append((saved_q, start_s, max(start_s + 0.25, end_s), ox, oy))
        overlay_count += 1

    look = options.look
    plate = plate_path(plates_dir, look.plate_id) if look.plate_id else None
    if look.plate_id and plate is None:
        raise ValueError(f"Backdrop plate '{look.plate_id}' not found on rig.")

    cmd = ["ffmpeg", "-y", "-i", str(source)]
    next_input = 1
    plate_input: int | None = None
    if plate is not None:
        cmd.extend(["-loop", "1", "-i", str(plate)])
        plate_input = next_input
        next_input += 1
    broll_inputs: list[int] = []
    for media_path, _, _, is_vid, _, _ in broll_layers:
        if is_vid:
            cmd.extend(["-stream_loop", "-1", "-i", str(media_path)])
        else:
            cmd.extend(["-loop", "1", "-i", str(media_path)])
        broll_inputs.append(next_input)
        next_input += 1
    png_inputs: list[int] = []
    for png, _, _, _, _ in timed_pngs:
        cmd.extend(["-i", str(png)])
        png_inputs.append(next_input)
        next_input += 1

    parts: list[str] = []
    if plate_input is not None:
        inset = int(round(min(width, height) * 0.083))
        pw, ph = width - 2 * inset, height - 2 * inset
        pw -= pw % 2
        ph -= ph % 2
        blur_radius = int(round(look.blur_percent / 100.0 * 24))
        bg_chain = f"[{plate_input}:v]scale={width}:{height}:force_original_aspect_ratio=increase,crop={width}:{height}"
        if blur_radius > 0:
            bg_chain += f",boxblur={blur_radius}:1"
        parts.append(bg_chain + ",fps=30,format=yuv420p[bg]")
        frame_w, frame_h = pw, ph
    else:
        inset = 0
        frame_w, frame_h = width, height

    base_fit = f"scale={frame_w}:{frame_h}:force_original_aspect_ratio=increase,crop={frame_w}:{frame_h},fps=30"
    split_branches: list[str] = ["p_norm"]
    if punch_windows:
        split_branches.append("p_zoom")
    if pip_windows:
        split_branches.append("p_pip_src")
    if split_windows:
        split_branches.append("p_split_src")

    if len(split_branches) > 1:
        parts.append(f"[0:v]split={len(split_branches)}" + "".join(f"[{b}]" for b in split_branches))
        if punch_windows:
            zw = int(round(frame_w * PUNCH_IN_SCALE))
            zh = int(round(frame_h * PUNCH_IN_SCALE))
            zw += zw % 2
            zh += zh % 2
            parts.append(f"[p_norm]{base_fit}[p_n]")
            parts.append(
                f"[p_zoom]scale={zw}:{zh}:force_original_aspect_ratio=increase,crop={frame_w}:{frame_h},fps=30[p_z]"
            )
            parts.append(f"[p_n][p_z]overlay=0:0:enable='{_between(punch_windows)}'[pres0]")
        else:
            parts.append(f"[p_norm]{base_fit}[pres0]")
        if pip_windows:
            parts.append(
                f"[p_pip_src]scale={pip_w}:{pip_h}:force_original_aspect_ratio=increase,crop={pip_w}:{pip_h},fps=30[vpip]"
            )
        if split_windows:
            parts.append(
                f"[p_split_src]scale={split_w}:{split_h}:force_original_aspect_ratio=increase,crop={split_w}:{split_h},fps=30[vsplit]"
            )
    else:
        parts.append(f"[0:v]{base_fit}[pres0]")

    pres_label = "pres0"
    if look.border:
        border_px = max(2, int(round(2 * scale)))
        if plate_input is not None:
            parts.append(f"[{pres_label}]drawbox=x=0:y=0:w=iw:h=ih:color=white@0.95:t={border_px}[pres1]")
        else:
            edge = int(round(12 * scale))
            parts.append(
                f"[{pres_label}]drawbox=x={edge}:y={edge}:w=iw-{2 * edge}:h=ih-{2 * edge}:color=white@0.95:t={border_px}[pres1]"
            )
        pres_label = "pres1"

    if plate_input is not None:
        parts.append(f"[bg][{pres_label}]overlay={inset}:{inset}:shortest=1[v0]")
    else:
        parts.append(f"[{pres_label}]null[v0]")

    cur_v = "v0"
    # Composite B-roll cutaways FIRST (with real visual transitions), then presenter PiP/Split, then graphics overlays!
    for bi, ((_, s_sec, e_sec, is_vid, trans, dur_s), in_idx) in enumerate(zip(broll_layers, broll_inputs)):
        layer_lbl = f"broll_in_{bi}"
        if is_vid:
            chain = f"[{in_idx}:v]scale={width}:{height}:force_original_aspect_ratio=increase,crop={width}:{height},fps=30,setpts=PTS-STARTPTS+{s_sec:.3f}/TB,format=yuva420p"
        else:
            chain = f"[{in_idx}:v]fps=30,format=yuva420p"
        if trans in ("fade", "dissolve", "fadeblack"):
            fade_out_st = max(s_sec, e_sec - dur_s)
            chain += f",fade=t=in:st={s_sec:.3f}:d={dur_s:.3f}:alpha=1,fade=t=out:st={fade_out_st:.3f}:d={dur_s:.3f}:alpha=1"
        parts.append(f"{chain}[{layer_lbl}]")
        next_v = f"vb_{bi}"
        if trans == "wipeleft":
            x_expr = f"'if(lt(t,{s_sec + dur_s:.3f}),W*(1-(t-{s_sec:.3f})/{dur_s:.3f}),0)'"
            parts.append(f"[{cur_v}][{layer_lbl}]overlay=x={x_expr}:y=0:shortest=1:enable='between(t,{s_sec:.3f},{e_sec:.3f})'[{next_v}]")
        elif trans == "wiperight":
            x_expr = f"'if(lt(t,{s_sec + dur_s:.3f}),-W*(1-(t-{s_sec:.3f})/{dur_s:.3f}),0)'"
            parts.append(f"[{cur_v}][{layer_lbl}]overlay=x={x_expr}:y=0:shortest=1:enable='between(t,{s_sec:.3f},{e_sec:.3f})'[{next_v}]")
        elif trans == "slideup":
            y_expr = f"'if(lt(t,{s_sec + dur_s:.3f}),H*(1-(t-{s_sec:.3f})/{dur_s:.3f}),0)'"
            parts.append(f"[{cur_v}][{layer_lbl}]overlay=x=0:y={y_expr}:shortest=1:enable='between(t,{s_sec:.3f},{e_sec:.3f})'[{next_v}]")
        else:
            parts.append(f"[{cur_v}][{layer_lbl}]overlay=0:0:shortest=1:enable='between(t,{s_sec:.3f},{e_sec:.3f})'[{next_v}]")
        cur_v = next_v

    if pip_windows:
        parts.append(
            f"[{cur_v}][vpip]overlay={pip_x}:{pip_y}:shortest=1:enable='{_between(pip_windows)}'[v_with_pip]"
        )
        cur_v = "v_with_pip"
    if split_windows:
        parts.append(
            f"[{cur_v}][vsplit]overlay={split_x}:{split_y}:shortest=1:enable='{_between(split_windows)}'[v_with_split]"
        )
        cur_v = "v_with_split"
    if black_dip_windows:
        parts.append(
            f"[{cur_v}]drawbox=x=0:y=0:w=iw:h=ih:color=black@0.92:t=fill:enable='{_between(black_dip_windows)}'[v_dip]"
        )
        cur_v = "v_dip"

    for i, ((_, s_sec, e_sec, ox, oy), in_idx) in enumerate(zip(timed_pngs, png_inputs)):
        next_v = f"vo_{i}"
        parts.append(
            f"[{cur_v}][{in_idx}:v]overlay={ox}:{oy}:eof_action=repeat:enable='between(t,{s_sec:.3f},{e_sec:.3f})'[{next_v}]"
        )
        cur_v = next_v
    graded = cur_v
    grade_filters: list[str] = []
    if abs(look.brightness_ev) > 1e-6:
        gain = round(2.0 ** look.brightness_ev, 4)
        grade_filters.append(f"colorchannelmixer=rr={gain}:gg={gain}:bb={gain}")
    if look.light == "warm":
        grade_filters.append(f"colortemperature=temperature={WARM_TEMPERATURE_K}")
    elif look.light == "cool":
        grade_filters.append(f"colortemperature=temperature={COOL_TEMPERATURE_K}")
    if look.grain:
        grade_filters.append(f"noise=alls={GRAIN_STRENGTH}:allf=t")
    grade_filters.append("format=yuv420p")
    parts.append(f"[{graded}]" + ",".join(grade_filters) + "[vout]")

    cmd.extend(
        [
            "-filter_complex",
            ";".join(parts),
            "-map",
            "[vout]",
            "-map",
            "0:a?",
            "-t",
            f"{total_ms / 1000.0:.3f}",
            "-c:v",
            "libx264",
            "-preset",
            "fast",
            "-crf",
            "20",
            "-pix_fmt",
            "yuv420p",
            "-c:a",
            "aac",
            "-ar",
            "48000",
            "-b:a",
            "256k",
            "-movflags",
            "+faststart",
            str(out_mp4),
        ]
    )
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False, timeout=300)
    if proc.returncode != 0 or not out_mp4.is_file() or out_mp4.stat().st_size == 0:
        tail = (proc.stderr or "").strip().splitlines()[-4:]
        raise RuntimeError("ffmpeg studio cut failed: " + " | ".join(tail))

    def remapped_entries(items: list[dict[str, Any]]) -> list[dict[str, Any]]:
        entries = []
        for item in items:
            window = remapped_window(item)
            entries.append(
                {
                    "id": str(item.get("id") or ""),
                    "start_ms": window[0] if window else 0,
                    "end_ms": window[1] if window else 0,
                }
            )
        return entries

    remapped_clauses = remapped_entries(spoken_clauses)
    return {
        "source_duration_ms": source_total_ms,
        "edit_range_count": len(edit_ranges or []),
        "removed_edit_ms": sum(e - s for s, e in edit_gaps),
        "broll_segments": remapped_entries(list(broll_segments or [])),
        "broll_cut_count": broll_count,
        "transition_count": transition_count,
        "applied_overlay_count": overlay_count,
        "caption_count": caption_count,
        "punch_in_count": len(punch_windows),
        "removed_silence_gap_count": len(silence_gaps),
        "removed_silence_ms": sum(e - s for s, e in silence_gaps),
        "aspect": options.aspect,
        "clauses": remapped_clauses,
    }

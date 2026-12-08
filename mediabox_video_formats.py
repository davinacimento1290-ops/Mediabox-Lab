"""Perfis de proporção e filtros de enquadramento do MEDIABOX Studio."""
from __future__ import annotations

from dataclasses import dataclass


PRESETS = {
    "shorts": {"label": "YouTube Shorts", "ratio": "9:16", "width": 1080, "height": 1920},
    "reels": {"label": "Instagram Reels", "ratio": "9:16", "width": 1080, "height": 1920},
    "tiktok": {"label": "TikTok", "ratio": "9:16", "width": 1080, "height": 1920},
    "instagram_feed": {"label": "Instagram Feed", "ratio": "4:5", "width": 1080, "height": 1350},
    "instagram_square": {"label": "Instagram Feed quadrado", "ratio": "1:1", "width": 1080, "height": 1080},
    "youtube": {"label": "YouTube", "ratio": "16:9", "width": 1920, "height": 1080},
}

RATIOS = {
    "9:16": (9, 16),
    "4:5": (4, 5),
    "1:1": (1, 1),
    "16:9": (16, 9),
}


@dataclass(frozen=True)
class VideoFormat:
    preset: str
    label: str
    ratio: str
    width: int
    height: int
    fit_mode: str
    quality: str


def resolve_format(preset: str, ratio: str | None = None,
                   fit_mode: str = "fit", quality: str = "1080") -> VideoFormat:
    """Resolve platform preset, optional ratio override and output resolution."""
    if preset not in PRESETS:
        raise ValueError("Escolha uma plataforma válida.")
    if fit_mode not in {"fit", "blur", "fill"}:
        raise ValueError("Modo de enquadramento inválido.")
    if quality not in {"480", "720", "1080"}:
        raise ValueError("Qualidade de exportação inválida.")

    base = PRESETS[preset]
    selected_ratio = ratio if ratio in RATIOS else base["ratio"]
    rw, rh = RATIOS[selected_ratio]
    long_edge = 1080 if quality == "1080" else 720 if quality == "720" else 480

    # Preserve each platform's exact 1080p canvas, scaling both axes uniformly.
    if selected_ratio == "16:9":
        width, height = (1920, 1080) if quality == "1080" else (1280, 720) if quality == "720" else (854, 480)
    else:
        width = long_edge
        height = int(round(width * rh / rw))
        height += height % 2
    return VideoFormat(
        preset=preset,
        label=base["label"],
        ratio=selected_ratio,
        width=width,
        height=height,
        fit_mode=fit_mode,
        quality=quality,
    )


def build_filter_complex(profile: VideoFormat, post_filters: list[str]) -> str:
    """Build a single FFmpeg graph; fit never crops the source frame."""
    w, h = profile.width, profile.height
    mode = profile.fit_mode
    if mode == "fit":
        graph = (
            f"[0:v]scale={w}:{h}:force_original_aspect_ratio=decrease,"
            f"pad={w}:{h}:(ow-iw)/2:(oh-ih)/2:color=black,setsar=1[vbase]"
        )
    elif mode == "fill":
        graph = (
            f"[0:v]scale={w}:{h}:force_original_aspect_ratio=increase,"
            f"crop={w}:{h},setsar=1[vbase]"
        )
    else:
        graph = (
            f"[0:v]split=2[bg][fg];"
            f"[bg]scale={w}:{h}:force_original_aspect_ratio=increase,"
            f"crop={w}:{h},gblur=sigma=24:steps=2,eq=brightness=-0.18[bgblur];"
            f"[fg]scale={w}:{h}:force_original_aspect_ratio=decrease[fgfit];"
            f"[bgblur][fgfit]overlay=(W-w)/2:(H-h)/2,setsar=1[vbase]"
        )
    chain = [item for item in post_filters if item]
    if chain:
        graph += ";[vbase]" + ",".join(chain) + "[vout]"
    else:
        graph += ";[vbase]null[vout]"
    return graph

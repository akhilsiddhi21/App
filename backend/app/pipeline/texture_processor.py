from __future__ import annotations

import math
import subprocess
import tempfile
from pathlib import Path
from typing import Dict, List, Tuple

import numpy as np
from PIL import Image

from app.config import MAX_MATERIALS, MAX_TEXTURE_SIZE, PVRTEX_TOOL_BIN
from app.pipeline.rw_txd import TXDTextureEntry


def _nearest_power_of_two_clamped(val: int, max_dim: int = MAX_TEXTURE_SIZE) -> int:
    pot = 1
    while pot * 2 <= val and pot * 2 <= max_dim:
        pot *= 2
    if pot < val and pot * 2 <= max_dim:
        pot *= 2
    return max(16, min(pot, max_dim))


def _encode_dxt1_block_batch(rgba_blocks: np.ndarray) -> bytes:
    """
    Fast NumPy DXT1 (BC1) 4x4 block compressor.
    rgba_blocks shape: (N, 16, 4) uint8
    Returns 8 * N bytes.
    """
    rgb = rgba_blocks[:, :, :3].astype(np.float32)  # (N, 16, 3)
    # Endpoint selection via luminance min/max
    lum = rgb[:, :, 0] * 0.299 + rgb[:, :, 1] * 0.587 + rgb[:, :, 2] * 0.114
    min_idx = np.argmin(lum, axis=1)
    max_idx = np.argmax(lum, axis=1)

    n = rgb.shape[0]
    c0_rgb = rgb[np.arange(n), max_idx]  # (N, 3)
    c1_rgb = rgb[np.arange(n), min_idx]  # (N, 3)

    def to_rgb565(c: np.ndarray) -> np.ndarray:
        r = np.clip(np.round(c[:, 0] * 31.0 / 255.0), 0, 31).astype(np.uint16)
        g = np.clip(np.round(c[:, 1] * 63.0 / 255.0), 0, 63).astype(np.uint16)
        b = np.clip(np.round(c[:, 2] * 31.0 / 255.0), 0, 31).astype(np.uint16)
        return (r << 11) | (g << 5) | b

    c0 = to_rgb565(c0_rgb)
    c1 = to_rgb565(c1_rgb)

    # Ensure c0 > c1 for 4-color opaque DXT1 mode
    swap = c0 < c1
    c0_fixed = np.where(swap, c1, c0)
    c1_fixed = np.where(swap, c0, c1)
    c0_rgb_fixed = np.where(swap[:, None], c1_rgb, c0_rgb)
    c1_rgb_fixed = np.where(swap[:, None], c0_rgb, c1_rgb)

    # 4 palette colors: 0=c0, 1=c1, 2=(2*c0+c1)/3, 3=(c0+2*c1)/3
    pal = np.stack(
        [
            c0_rgb_fixed,
            c1_rgb_fixed,
            (2.0 * c0_rgb_fixed + c1_rgb_fixed) / 3.0,
            (c0_rgb_fixed + 2.0 * c1_rgb_fixed) / 3.0,
        ],
        axis=1,
    )  # (N, 4, 3)

    diff = rgb[:, :, None, :] - pal[:, None, :, :]  # (N, 16, 4, 3)
    dist2 = np.sum(diff * diff, axis=-1)  # (N, 16, 4)
    best = np.argmin(dist2, axis=-1).astype(np.uint32)  # (N, 16)

    shifts = (np.arange(16, dtype=np.uint32) * 2)[None, :]
    indices = np.sum(best << shifts, axis=1).astype(np.uint32)

    out = np.empty((n,), dtype=np.dtype([("c0", "<u2"), ("c1", "<u2"), ("idx", "<u4")]))
    out["c0"] = c0_fixed
    out["c1"] = c1_fixed
    out["idx"] = indices
    return out.tobytes()


def _encode_dxt5_block_batch(rgba_blocks: np.ndarray) -> bytes:
    """
    Fast NumPy DXT5 (BC3) 4x4 block compressor (8-byte alpha + 8-byte DXT1 color).
    Returns 16 * N bytes.
    """
    n = rgba_blocks.shape[0]
    alpha = rgba_blocks[:, :, 3].astype(np.float32)  # (N, 16)
    a0 = np.max(alpha, axis=1)
    a1 = np.min(alpha, axis=1)

    a0_u8 = np.clip(np.round(a0), 0, 255).astype(np.uint8)
    a1_u8 = np.clip(np.round(a1), 0, 255).astype(np.uint8)

    # Build 8-level alpha palette (a0 > a1 mode)
    a0_f = a0_u8.astype(np.float32)
    a1_f = a1_u8.astype(np.float32)
    alphas = [a0_f, a1_f]
    for i in range(1, 7):
        alphas.append(((7 - i) * a0_f + i * a1_f) / 7.0)
    a_pal = np.stack(alphas, axis=1)  # (N, 8)

    a_dist = np.abs(alpha[:, :, None] - a_pal[:, None, :])
    a_idx = np.argmin(a_dist, axis=-1).astype(np.uint64)  # (N, 16)
    a_shifts = (np.arange(16, dtype=np.uint64) * 3)[None, :]
    a_bits = np.sum(a_idx << a_shifts, axis=1)  # 48-bit packed

    color_bytes = np.frombuffer(_encode_dxt1_block_batch(rgba_blocks), dtype=np.uint8).reshape(n, 8)
    alpha_bytes = np.empty((n, 8), dtype=np.uint8)
    alpha_bytes[:, 0] = a0_u8
    alpha_bytes[:, 1] = a1_u8
    for b in range(6):
        alpha_bytes[:, 2 + b] = ((a_bits >> (8 * b)) & 0xFF).astype(np.uint8)

    combined = np.concatenate([alpha_bytes, color_bytes], axis=1)
    return combined.tobytes()


def encode_image_to_dxt(img: Image.Image, use_dxt5: bool) -> bytes:
    rgba = np.array(img.convert("RGBA"), dtype=np.uint8)
    h, w, _ = rgba.shape
    pad_h = (4 - (h % 4)) % 4
    pad_w = (4 - (w % 4)) % 4
    if pad_h or pad_w:
        rgba = np.pad(rgba, ((0, pad_h), (0, pad_w), (0, 0)), mode="edge")
    ph, pw, _ = rgba.shape
    blocks = rgba.reshape(ph // 4, 4, pw // 4, 4, 4).swapaxes(1, 2).reshape(-1, 16, 4)
    return _encode_dxt5_block_batch(blocks) if use_dxt5 else _encode_dxt1_block_batch(blocks)


def encode_image_to_pvrtc4_cli(img: Image.Image) -> bytes | None:
    if not PVRTEX_TOOL_BIN:
        return None
    with tempfile.TemporaryDirectory() as tmp:
        src = Path(tmp) / "src.png"
        out_pvr = Path(tmp) / "out.pvr"
        img.convert("RGBA").save(src)
        cmd = [PVRTEX_TOOL_BIN, "-i", str(src), "-o", str(out_pvr), "-f", "PVRTC1_4,UBN,lRGB"]
        proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
        if proc.returncode != 0 or not out_pvr.exists():
            return None
        raw = out_pvr.read_bytes()
        # PVRv3 header is 52 bytes + metadata size (uint32 at offset 48)
        if len(raw) > 52:
            meta_size = int.from_bytes(raw[48:52], "little")
            return raw[52 + meta_size :]
    return None


def prepare_mobile_textures(
    texture_paths: Dict[str, Path],
    preferred_compression: str = "dxt",
) -> Tuple[List[TXDTextureEntry], List[str]]:
    """
    Resizes textures to POT <= 512x512, enforces <= 5 materials, generates mipmaps,
    and compresses to DXT1/DXT5 or PVRTC4/RGBA32.
    """
    warnings: List[str] = []
    items = list(texture_paths.items())

    if len(items) > MAX_MATERIALS:
        warnings.append(
            f"Input had {len(items)} textures/materials; consolidated to {MAX_MATERIALS} to respect GTA SA mobile limit."
        )
        items = items[:MAX_MATERIALS]

    entries: List[TXDTextureEntry] = []
    for tex_name, path in items:
        img = Image.open(path).convert("RGBA")
        orig_w, orig_h = img.size
        target_w = _nearest_power_of_two_clamped(orig_w, MAX_TEXTURE_SIZE)
        target_h = _nearest_power_of_two_clamped(orig_h, MAX_TEXTURE_SIZE)
        if (orig_w, orig_h) != (target_w, target_h):
            img = img.resize((target_w, target_h), Image.Resampling.LANCZOS)

        alpha_extrema = img.getchannel("A").getextrema()
        has_alpha = alpha_extrema[0] < 250

        # Build mipmap chain down to 4x4
        mip_images: List[Image.Image] = [img]
        mw, mh = target_w, target_h
        while mw > 4 and mh > 4:
            mw = max(4, mw // 2)
            mh = max(4, mh // 2)
            mip_images.append(img.resize((mw, mh), Image.Resampling.LANCZOS))

        pref = preferred_compression.lower()
        comp_tag = "DXT5" if has_alpha else "DXT1"
        mip_bytes: List[bytes] = []

        if pref == "pvr":
            pvr_top = encode_image_to_pvrtc4_cli(img)
            if pvr_top is not None:
                comp_tag = "PVRTC4"
                for m_img in mip_images:
                    encoded = encode_image_to_pvrtc4_cli(m_img)
                    if encoded is None:
                        break
                    mip_bytes.append(encoded)
            else:
                warnings.append(
                    f"PVRTexToolCLI not found on server; fell back to {comp_tag} mobile compression for '{tex_name}'."
                )

        if not mip_bytes and pref == "rgba32":
            comp_tag = "RGBA32"
            for m_img in mip_images:
                rgba = np.array(m_img.convert("RGBA"), dtype=np.uint8)
                bgra = rgba[:, :, [2, 1, 0, 3]]
                mip_bytes.append(bgra.tobytes())
        elif not mip_bytes:
            use_dxt5 = has_alpha
            comp_tag = "DXT5" if use_dxt5 else "DXT1"
            for m_img in mip_images:
                mip_bytes.append(encode_image_to_dxt(m_img, use_dxt5=use_dxt5))

        entries.append(
            TXDTextureEntry(
                name=tex_name[:31],
                alpha_name="",
                width=target_w,
                height=target_h,
                compression=comp_tag,
                mipmaps=mip_bytes,
                has_alpha=has_alpha,
            )
        )

    return entries, warnings

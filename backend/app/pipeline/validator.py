from __future__ import annotations

import math
from pathlib import Path
from typing import Dict, List

from app.config import (
    DAMAGEABLE_PARTS,
    MAX_MATERIALS,
    MAX_TEXTURE_SIZE,
    MAX_TRIANGLES,
    REQUIRED_CAR_FRAMES,
    RW_VERSION_GTASA,
    WARN_TRIANGLES,
)
from app.models import ValidationReport, WheelPivotInfo
from app.pipeline.rw_dff import read_dff_summary
from app.pipeline.rw_txd import read_txd_summary


def _is_power_of_two(n: int) -> bool:
    return n > 0 and (n & (n - 1)) == 0


def validate_dff_txd(
    dff_path: Path,
    txd_path: Path,
    extra_warnings: List[str] | None = None,
) -> ValidationReport:
    warnings: List[str] = list(extra_warnings or [])
    errors: List[str] = []

    if not dff_path.exists():
        errors.append(f"Missing generated DFF file: {dff_path.name}")
    if not txd_path.exists():
        errors.append(f"Missing generated TXD file: {txd_path.name}")
    if errors:
        return ValidationReport(
            passed=False,
            triangle_count=0,
            material_count=0,
            texture_count=0,
            max_texture_dimension=0,
            warnings=warnings,
            errors=errors,
        )

    dff = read_dff_summary(dff_path)
    txd = read_txd_summary(txd_path)

    # 1. RenderWare version check
    if dff.rw_version != RW_VERSION_GTASA:
        errors.append(
            f"DFF RenderWare version is 0x{dff.rw_version:08X}; expected GTA SA 0x{RW_VERSION_GTASA:08X}."
        )
    if txd.rw_version != RW_VERSION_GTASA:
        errors.append(
            f"TXD RenderWare version is 0x{txd.rw_version:08X}; expected GTA SA 0x{RW_VERSION_GTASA:08X}."
        )

    # 2. Triangle budget check
    if dff.total_triangles <= 0:
        errors.append("DFF contains 0 triangles.")
    elif dff.total_triangles >= MAX_TRIANGLES:
        errors.append(
            f"Triangle count ({dff.total_triangles}) exceeds GTA SA Android limit (< {MAX_TRIANGLES})."
        )
    elif dff.total_triangles >= WARN_TRIANGLES:
        warnings.append(
            f"High triangle count ({dff.total_triangles}/{MAX_TRIANGLES}); may drop FPS on low-end mobile GPUs."
        )

    # 3. Material count check
    distinct_tex_count = len(dff.texture_names)
    if distinct_tex_count > MAX_MATERIALS:
        errors.append(f"Material/texture slot count ({distinct_tex_count}) exceeds limit ({MAX_MATERIALS}).")
    elif distinct_tex_count == MAX_MATERIALS:
        warnings.append(f"Using maximum {MAX_MATERIALS}/{MAX_MATERIALS} materials; consider baking into fewer sheets.")

    # 4. Frame hierarchy & ok/dam variants check
    frame_names = [f.name for f in dff.frames]
    frame_set = set(frame_names)
    missing_frames = [req for req in REQUIRED_CAR_FRAMES if req not in frame_set]
    if missing_frames:
        errors.append(f"Missing required GTA SA frames: {', '.join(missing_frames)}")

    missing_ok_dam = []
    for part in DAMAGEABLE_PARTS:
        if f"{part}_ok" not in frame_set:
            missing_ok_dam.append(f"{part}_ok")
        if f"{part}_dam" not in frame_set:
            missing_ok_dam.append(f"{part}_dam")
    if missing_ok_dam:
        warnings.append(
            f"Some damageable _ok/_dam child atomics were not populated ({', '.join(missing_ok_dam[:6])}); "
            "parts will remain intact on collision."
        )

    # 5. Wheel dummy pivot sanity check
    frame_by_name = {f.name: f for f in dff.frames}
    wheel_pivots: List[WheelPivotInfo] = []
    for w_name in ["wheel_lf_dummy", "wheel_rf_dummy", "wheel_lb_dummy", "wheel_rb_dummy"]:
        f = frame_by_name.get(w_name)
        if f:
            px, py, pz = f.position
            wheel_pivots.append(WheelPivotInfo(name=w_name, x=round(px, 4), y=round(py, 4), z=round(pz, 4)))
            if math.isclose(px, 0.0, abs_tol=0.05) or math.isclose(py, 0.0, abs_tol=0.05):
                warnings.append(f"Wheel pivot '{w_name}' is unusually close to origin ({px:.2f}, {py:.2f}, {pz:.2f}).")

    if "wheel_lf_dummy" in frame_by_name and "wheel_rf_dummy" in frame_by_name:
        lf = frame_by_name["wheel_lf_dummy"].position
        rf = frame_by_name["wheel_rf_dummy"].position
        if lf[0] >= 0 or rf[0] <= 0:
            warnings.append("Front wheel X pivots may be inverted (LF should be negative X, RF positive X).")

    # 6. Texture size, POT, and compression validation
    max_dim = 0
    tex_sizes: Dict[str, str] = {}
    tex_formats: Dict[str, str] = {}
    txd_names = set()

    for t in txd.textures:
        txd_names.add(t.name)
        tex_sizes[t.name] = f"{t.width}x{t.height}"
        tex_formats[t.name] = t.format_tag
        max_dim = max(max_dim, t.width, t.height)

        if t.width > MAX_TEXTURE_SIZE or t.height > MAX_TEXTURE_SIZE:
            errors.append(
                f"Texture '{t.name}' ({t.width}x{t.height}) exceeds mobile max {MAX_TEXTURE_SIZE}x{MAX_TEXTURE_SIZE}."
            )
        if not _is_power_of_two(t.width) or not _is_power_of_two(t.height):
            errors.append(f"Texture '{t.name}' ({t.width}x{t.height}) is not power-of-two.")
        if t.format_tag == "RGBA32":
            warnings.append(f"Texture '{t.name}' is uncompressed RGBA32; DXT1/DXT5 or PVRTC4 is recommended for mobile.")

    for dff_tex in dff.texture_names:
        if dff_tex not in txd_names:
            warnings.append(f"DFF references texture '{dff_tex}' which was not found in TXD dictionary.")

    return ValidationReport(
        passed=len(errors) == 0,
        rw_version=f"0x{dff.rw_version:08X}",
        triangle_count=dff.total_triangles,
        max_triangles=MAX_TRIANGLES,
        material_count=max(distinct_tex_count, 1 if dff.total_triangles > 0 else 0),
        max_materials=MAX_MATERIALS,
        texture_count=len(txd.textures),
        max_texture_dimension=max_dim,
        texture_sizes=tex_sizes,
        texture_formats=tex_formats,
        frame_names=frame_names,
        missing_frames=missing_frames,
        wheel_pivots=wheel_pivots,
        dff_size_bytes=dff_path.stat().st_size,
        txd_size_bytes=txd_path.stat().st_size,
        warnings=warnings,
        errors=errors,
    )

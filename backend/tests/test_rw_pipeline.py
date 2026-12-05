from __future__ import annotations

import sys
from pathlib import Path

from PIL import Image

BACKEND_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(BACKEND_ROOT))

from app.config import DEFAULT_TEMPLATE_DFF, RW_VERSION_GTASA
from app.pipeline.orchestrator import job_manager
from app.pipeline.rw_dff import RWAtomic, RWClump, RWFrame, RWGeometry, RWMaterial, read_dff_summary, write_dff
from app.pipeline.rw_txd import read_txd_summary, write_txd
from app.pipeline.texture_processor import prepare_mobile_textures
from app.pipeline.validator import validate_dff_txd
from scripts.create_template_dff import build_template_car_clump


def test_template_dff_round_trip(tmp_path: Path) -> None:
    tpl_path = tmp_path / "tpl.dff"
    write_dff(build_template_car_clump(), tpl_path)
    summary = read_dff_summary(tpl_path)

    assert summary.rw_version == RW_VERSION_GTASA
    frame_names = [f.name for f in summary.frames]
    for required in [
        "chassis",
        "wheel_lf_dummy",
        "wheel_rf_dummy",
        "wheel_lb_dummy",
        "wheel_rb_dummy",
        "bonnet_dummy",
        "boot_dummy",
        "door_lf_dummy",
        "door_rf_dummy",
        "bumper_f_dummy",
        "bumper_r_dummy",
    ]:
        assert required in frame_names


def test_full_dff_txd_validation_pass(tmp_path: Path) -> None:
    # Create synthetic car texture (1024x768 -> should resize to 512x512 POT DXT1)
    tex_png = tmp_path / "car_body_diff.png"
    Image.new("RGB", (1024, 768), color=(210, 45, 45)).save(tex_png)

    txd_entries, warnings = prepare_mobile_textures({"car_body_diff": tex_png}, preferred_compression="dxt")
    txd_path = tmp_path / "elegy.txd"
    write_txd(txd_entries, txd_path)

    txd_summary = read_txd_summary(txd_path)
    assert txd_summary.rw_version == RW_VERSION_GTASA
    assert len(txd_summary.textures) == 1
    assert txd_summary.textures[0].width == 512
    assert txd_summary.textures[0].height == 512
    assert txd_summary.textures[0].format_tag == "DXT1"

    # Build valid car clump using template hierarchy + low-poly geometry
    tpl_summary = read_dff_summary(DEFAULT_TEMPLATE_DFF)
    geom = RWGeometry(
        vertices=[(-0.8, -1.8, -0.3), (0.8, -1.8, -0.3), (0.0, 1.8, 0.5)],
        normals=[(0.0, 0.0, 1.0)] * 3,
        uvs=[(0.0, 0.0), (1.0, 0.0), (0.5, 1.0)],
        triangles=[(0, 1, 2, 0)],
        materials=[RWMaterial(name="vehicle_body", texture_name="car_body_diff")],
    )
    clump = RWClump(
        frames=tpl_summary.frames,
        geometries=[geom],
        atomics=[RWAtomic(frame_index=1, geometry_index=0)],
    )
    dff_path = tmp_path / "elegy.dff"
    write_dff(clump, dff_path)

    report = validate_dff_txd(dff_path, txd_path, extra_warnings=warnings)
    assert report.passed, f"Expected pass, got errors: {report.errors}"
    assert report.triangle_count == 1
    assert report.max_texture_dimension == 512
    assert len(report.wheel_pivots) == 4


def test_validator_rejects_over_12k_triangles(tmp_path: Path) -> None:
    tex_png = tmp_path / "car_body_diff.png"
    Image.new("RGB", (256, 256), color=(20, 120, 220)).save(tex_png)
    txd_entries, _ = prepare_mobile_textures({"car_body_diff": tex_png}, preferred_compression="dxt")
    txd_path = tmp_path / "heavy.txd"
    write_txd(txd_entries, txd_path)

    tpl_summary = read_dff_summary(DEFAULT_TEMPLATE_DFF)
    tris = [(0, 1, 2, 0)] * 12500
    geom = RWGeometry(
        vertices=[(-1.0, -1.0, 0.0), (1.0, -1.0, 0.0), (0.0, 1.0, 0.0)],
        normals=[(0.0, 0.0, 1.0)] * 3,
        uvs=[(0.0, 0.0), (1.0, 0.0), (0.5, 1.0)],
        triangles=tris,
        materials=[RWMaterial(name="vehicle_body", texture_name="car_body_diff")],
    )
    dff_path = tmp_path / "heavy.dff"
    write_dff(
        RWClump(frames=tpl_summary.frames, geometries=[geom], atomics=[RWAtomic(frame_index=1, geometry_index=0)]),
        dff_path,
    )

    report = validate_dff_txd(dff_path, txd_path)
    assert not report.passed
    assert any("12000" in err for err in report.errors)

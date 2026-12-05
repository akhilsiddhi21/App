from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from app.config import DEFAULT_TEMPLATE_DFF
from app.pipeline.rw_dff import RWAtomic, RWClump, RWFrame, RWGeometry, RWMaterial, write_dff


def build_template_car_clump() -> RWClump:
    """
    Creates a clean, valid GTA San Andreas (RW 0x1803FFFF) vehicle hierarchy template DFF.
    Users can also drop any stock GTA SA car DFF (e.g. sultan.dff, elegy.dff) into
    backend/templates/template_car.dff to override this reference hierarchy.
    """
    frames = [
        RWFrame(name="chassis_dummy", position=(0.0, 0.0, 0.0), parent_index=-1),         # 0
        RWFrame(name="chassis", position=(0.0, 0.0, 0.0), parent_index=0),                # 1
        RWFrame(name="wheel_lf_dummy", position=(-0.82, 1.32, -0.32), parent_index=0),    # 2
        RWFrame(name="wheel_rf_dummy", position=(0.82, 1.32, -0.32), parent_index=0),     # 3
        RWFrame(name="wheel_lb_dummy", position=(-0.82, -1.28, -0.32), parent_index=0),   # 4
        RWFrame(name="wheel_rb_dummy", position=(0.82, -1.28, -0.32), parent_index=0),    # 5
        RWFrame(name="bonnet_dummy", position=(0.0, 0.72, 0.42), parent_index=0),         # 6
        RWFrame(name="bonnet_ok", position=(0.0, 0.0, 0.0), parent_index=6),              # 7
        RWFrame(name="bonnet_dam", position=(0.0, 0.0, 0.0), parent_index=6),             # 8
        RWFrame(name="boot_dummy", position=(0.0, -1.38, 0.44), parent_index=0),          # 9
        RWFrame(name="boot_ok", position=(0.0, 0.0, 0.0), parent_index=9),                # 10
        RWFrame(name="boot_dam", position=(0.0, 0.0, 0.0), parent_index=9),               # 11
        RWFrame(name="door_lf_dummy", position=(-0.86, 0.58, 0.05), parent_index=0),      # 12
        RWFrame(name="door_lf_ok", position=(0.0, 0.0, 0.0), parent_index=12),            # 13
        RWFrame(name="door_lf_dam", position=(0.0, 0.0, 0.0), parent_index=12),           # 14
        RWFrame(name="door_rf_dummy", position=(0.86, 0.58, 0.05), parent_index=0),       # 15
        RWFrame(name="door_rf_ok", position=(0.0, 0.0, 0.0), parent_index=15),            # 16
        RWFrame(name="door_rf_dam", position=(0.0, 0.0, 0.0), parent_index=15),           # 17
        RWFrame(name="bumper_f_dummy", position=(0.0, 2.02, -0.18), parent_index=0),      # 18
        RWFrame(name="bumper_f_ok", position=(0.0, 0.0, 0.0), parent_index=18),           # 19
        RWFrame(name="bumper_f_dam", position=(0.0, 0.0, 0.0), parent_index=18),          # 20
        RWFrame(name="bumper_r_dummy", position=(0.0, -2.02, -0.16), parent_index=0),     # 21
        RWFrame(name="bumper_r_ok", position=(0.0, 0.0, 0.0), parent_index=21),           # 22
        RWFrame(name="bumper_r_dam", position=(0.0, 0.0, 0.0), parent_index=21),          # 23
        RWFrame(name="headlights", position=(0.0, 2.05, 0.05), parent_index=0),           # 24
        RWFrame(name="taillights", position=(0.0, -2.05, 0.12), parent_index=0),          # 25
        RWFrame(name="exhaust", position=(0.48, -2.10, -0.35), parent_index=0),           # 26
        RWFrame(name="ped_frontseat", position=(-0.42, 0.05, 0.02), parent_index=0),      # 27
    ]

    # Minimal valid placeholder triangle geometry for chassis so template_car.dff is a valid RW Clump
    placeholder_geom = RWGeometry(
        vertices=[(-0.5, -0.5, 0.0), (0.5, -0.5, 0.0), (0.0, 0.5, 0.0)],
        normals=[(0.0, 0.0, 1.0)] * 3,
        uvs=[(0.0, 0.0), (1.0, 0.0), (0.5, 1.0)],
        triangles=[(0, 1, 2, 0)],
        materials=[RWMaterial(name="vehicle_body", texture_name="car_body_diff")],
    )
    return RWClump(
        frames=frames,
        geometries=[placeholder_geom],
        atomics=[RWAtomic(frame_index=1, geometry_index=0)],
    )


if __name__ == "__main__":
    clump = build_template_car_clump()
    write_dff(clump, DEFAULT_TEMPLATE_DFF)
    print(f"Wrote GTA SA template DFF to {DEFAULT_TEMPLATE_DFF}")

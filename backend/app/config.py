from __future__ import annotations

import os
import shutil
from pathlib import Path


BASE_DIR = Path(__file__).resolve().parent.parent
JOBS_DIR = Path(os.getenv("DFF_JOBS_DIR", str(BASE_DIR / "jobs")))
TEMPLATES_DIR = Path(os.getenv("DFF_TEMPLATES_DIR", str(BASE_DIR / "templates")))
DEFAULT_TEMPLATE_DFF = TEMPLATES_DIR / "template_car.dff"

BLENDER_BIN = os.getenv("BLENDER_BIN") or shutil.which("blender") or "blender"
TRIPOSR_REPO_DIR = Path(os.getenv("TRIPOSR_REPO_DIR", "/opt/TripoSR"))
TRIPOSR_MODEL_ID = os.getenv("TRIPOSR_MODEL_ID", "stabilityai/TripoSR")
PVRTEX_TOOL_BIN = os.getenv("PVRTEX_TOOL_BIN") or shutil.which("PVRTexToolCLI")

MAX_TRIANGLES = 12000
WARN_TRIANGLES = 10500
MAX_TEXTURE_SIZE = 512
MAX_MATERIALS = 5
RW_VERSION_GTASA = 0x1803FFFF

REQUIRED_CAR_FRAMES = [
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
]

DAMAGEABLE_PARTS = [
    "bonnet",
    "boot",
    "door_lf",
    "door_rf",
    "bumper_f",
    "bumper_r",
]

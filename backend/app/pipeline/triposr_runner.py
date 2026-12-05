from __future__ import annotations

import importlib.util
import sys
from pathlib import Path
from typing import Callable, Optional

from app.config import TRIPOSR_MODEL_ID, TRIPOSR_REPO_DIR


class PipelineStepError(RuntimeError):
    """Raised with an explicit user-facing message when a pipeline stage fails."""


def is_triposr_available() -> bool:
    if TRIPOSR_REPO_DIR.exists() and str(TRIPOSR_REPO_DIR) not in sys.path:
        sys.path.insert(0, str(TRIPOSR_REPO_DIR))
    return importlib.util.find_spec("tsr") is not None and importlib.util.find_spec("torch") is not None


def is_cuda_available() -> bool:
    try:
        import torch  # type: ignore

        return bool(torch.cuda.is_available())
    except Exception:
        return False


def run_triposr(
    image_path: Path,
    output_dir: Path,
    on_log: Optional[Callable[[str], None]] = None,
) -> Path:
    """
    Converts a single car reference image into a textured/vertex-colored 3D mesh (.obj)
    using open-source StabilityAI TripoSR + rembg foreground segmentation.
    """
    output_dir.mkdir(parents=True, exist_ok=True)
    raw_obj_path = output_dir / "raw_mesh.obj"

    if TRIPOSR_REPO_DIR.exists() and str(TRIPOSR_REPO_DIR) not in sys.path:
        sys.path.insert(0, str(TRIPOSR_REPO_DIR))

    try:
        import numpy as np
        import torch
        from PIL import Image
        from rembg import remove as rembg_remove
        from tsr.system import TSR  # type: ignore
        from tsr.utils import remove_background, resize_foreground  # type: ignore
    except ImportError as exc:
        raise PipelineStepError(
            "TripoSR dependencies are missing on the server "
            f"({exc}). Install TripoSR, PyTorch, and rembg per backend/README.md."
        ) from exc

    device = "cuda:0" if torch.cuda.is_available() else "cpu"
    if on_log:
        on_log(f"Loading TripoSR ({TRIPOSR_MODEL_ID}) on {device}...")

    try:
        src_image = Image.open(image_path).convert("RGBA")
        fg_image = remove_background(src_image, rembg_session=None)
        if fg_image is None:
            fg_image = rembg_remove(src_image)
        fg_image = resize_foreground(fg_image, ratio=0.85)

        rgb_arr = np.array(fg_image).astype(np.float32) / 255.0
        rgb_arr = rgb_arr[:, :, :3] * rgb_arr[:, :, 3:4] + (1.0 - rgb_arr[:, :, 3:4]) * 0.5
        prepared_img = Image.fromarray((rgb_arr * 255.0).astype(np.uint8))

        model = TSR.from_pretrained(
            TRIPOSR_MODEL_ID,
            config_name="config.yaml",
            weight_name="model.ckpt",
        )
        model.renderer.set_chunk_size(8192)
        model.to(device)

        if on_log:
            on_log("Inferring 3D triplane representation from car reference image...")

        with torch.no_grad():
            scene_codes = model([prepared_img], device=device)

        if on_log:
            on_log("Extracting high-resolution marching cubes mesh...")

        meshes = model.extract_mesh(scene_codes, has_vertex_color=True, resolution=256)
        if not meshes:
            raise PipelineStepError("TripoSR produced an empty mesh for this image.")

        meshes[0].export(str(raw_obj_path))
        if not raw_obj_path.exists() or raw_obj_path.stat().st_size == 0:
            raise PipelineStepError("TripoSR failed to write raw_mesh.obj to disk.")

        return raw_obj_path
    except PipelineStepError:
        raise
    except Exception as exc:
        raise PipelineStepError(f"TripoSR 3D reconstruction failed: {exc}") from exc

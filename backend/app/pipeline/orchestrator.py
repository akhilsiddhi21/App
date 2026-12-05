from __future__ import annotations

import json
import shutil
import subprocess
import threading
import uuid
import zipfile
from pathlib import Path
from typing import Dict, List, Optional, Tuple

from app.config import (
    BLENDER_BIN,
    DEFAULT_TEMPLATE_DFF,
    JOBS_DIR,
    RW_VERSION_GTASA,
)
from app.models import (
    CarPreset,
    JobStatusResponse,
    PipelineStage,
    StageLog,
    TextureCompression,
    VehicleType,
)
from app.pipeline.rw_dff import (
    RWAtomic,
    RWClump,
    RWFrame,
    RWGeometry,
    RWMaterial,
    read_dff_summary,
    write_dff,
)
from app.pipeline.rw_txd import write_txd
from app.pipeline.texture_processor import prepare_mobile_textures
from app.pipeline.triposr_runner import PipelineStepError, run_triposr
from app.pipeline.validator import validate_dff_txd


class JobManager:
    def __init__(self) -> None:
        self._jobs: Dict[str, JobStatusResponse] = {}
        self._lock = threading.Lock()
        JOBS_DIR.mkdir(parents=True, exist_ok=True)

    def create_job(
        self,
        image_bytes: bytes,
        original_filename: str,
        vehicle_type: VehicleType,
        car_preset: CarPreset,
        model_name: str,
        texture_compression: TextureCompression,
    ) -> JobStatusResponse:
        job_id = uuid.uuid4().hex[:12]
        safe_model = "".join(c for c in model_name.lower() if c.isalnum() or c == "_") or f"car_{job_id[:6]}"
        job_dir = JOBS_DIR / job_id
        job_dir.mkdir(parents=True, exist_ok=True)

        ext = Path(original_filename).suffix.lower() or ".png"
        input_path = job_dir / f"reference{ext}"
        input_path.write_bytes(image_bytes)

        job = JobStatusResponse(
            job_id=job_id,
            status=PipelineStage.QUEUED,
            progress=5,
            message="Job queued for 3D reconstruction...",
            model_name=safe_model,
            vehicle_type=vehicle_type,
            car_preset=car_preset,
            logs=[StageLog(stage=PipelineStage.QUEUED, message="Uploaded reference image", progress=5)],
        )
        with self._lock:
            self._jobs[job_id] = job

        worker = threading.Thread(
            target=self._run_pipeline,
            args=(job_id, job_dir, input_path, safe_model, car_preset, texture_compression),
            daemon=True,
        )
        worker.start()
        return job

    def get_job(self, job_id: str) -> Optional[JobStatusResponse]:
        with self._lock:
            return self._jobs.get(job_id)

    def get_bundle_path(self, job_id: str) -> Optional[Path]:
        job = self.get_job(job_id)
        if not job or job.status != PipelineStage.COMPLETED:
            return None
        bundle = JOBS_DIR / job_id / f"{job.model_name}_gtasa.zip"
        return bundle if bundle.exists() else None

    def get_artifact_path(self, job_id: str, ext: str) -> Optional[Path]:
        job = self.get_job(job_id)
        if not job or job.status != PipelineStage.COMPLETED:
            return None
        path = JOBS_DIR / job_id / f"{job.model_name}.{ext}"
        return path if path.exists() else None

    def _update(self, job_id: str, stage: PipelineStage, progress: int, message: str) -> None:
        with self._lock:
            job = self._jobs[job_id]
            job.status = stage
            job.progress = progress
            job.message = message
            job.logs.append(StageLog(stage=stage, message=message, progress=progress))

    def _fail(self, job_id: str, stage: PipelineStage, error_msg: str) -> None:
        with self._lock:
            job = self._jobs[job_id]
            job.status = PipelineStage.FAILED
            job.error = error_msg
            job.message = f"Failed at {stage.value}: {error_msg}"
            job.logs.append(StageLog(stage=PipelineStage.FAILED, message=job.message, progress=job.progress))

    def _extract_template_pivots(self) -> Tuple[List[RWFrame], Dict[str, List[float]]]:
        if not DEFAULT_TEMPLATE_DFF.exists():
            raise PipelineStepError(
                f"Template GTA SA DFF missing at {DEFAULT_TEMPLATE_DFF}. Run scripts/create_template_dff.py."
            )
        summary = read_dff_summary(DEFAULT_TEMPLATE_DFF)
        pivots = {f.name: [float(f.position[0]), float(f.position[1]), float(f.position[2])] for f in summary.frames}
        return summary.frames, pivots

    def _assemble_clump_from_parts(
        self,
        parts_data: Dict,
        template_frames: List[RWFrame],
    ) -> RWClump:
        wheel_pivots = parts_data.get("wheel_pivots", {})
        part_pivots = parts_data.get("part_pivots", {})
        parts = parts_data.get("parts", {})
        raw_mats = parts_data.get("materials", [])

        materials = [
            RWMaterial(
                name=m["name"],
                texture_name=m.get("texture_name"),
                color=tuple(m.get("color", [255, 255, 255, 255])),  # type: ignore[arg-type]
            )
            for m in raw_mats[:5]
        ] or [RWMaterial(name="vehicle_body", texture_name="car_body_diff")]

        # Build frame hierarchy grounded in the template DFF
        frames: List[RWFrame] = []
        name_to_idx: Dict[str, int] = {}

        for tf in template_frames:
            pos = tf.position
            if tf.name in wheel_pivots:
                wp = wheel_pivots[tf.name]
                pos = (float(wp[0]), float(wp[1]), float(wp[2]))
            elif tf.name in part_pivots:
                pp = part_pivots[tf.name]
                pos = (float(pp[0]), float(pp[1]), float(pp[2]))

            idx = len(frames)
            name_to_idx[tf.name] = idx
            frames.append(
                RWFrame(
                    name=tf.name,
                    rotation=tf.rotation,
                    position=pos,
                    parent_index=tf.parent_index,
                    matrix_flags=tf.matrix_flags,
                )
            )

        geometries: List[RWGeometry] = []
        atomics: List[RWAtomic] = []

        for frame_name, mesh_dict in parts.items():
            tris_raw = mesh_dict.get("triangles", [])
            verts_raw = mesh_dict.get("vertices", [])
            if not tris_raw or not verts_raw:
                continue

            if frame_name not in name_to_idx:
                # Attach any extra split part under chassis_dummy (index 0)
                idx = len(frames)
                name_to_idx[frame_name] = idx
                frames.append(RWFrame(name=frame_name, position=(0.0, 0.0, 0.0), parent_index=0))

            frame_idx = name_to_idx[frame_name]
            geom_idx = len(geometries)
            geometries.append(
                RWGeometry(
                    vertices=[(float(v[0]), float(v[1]), float(v[2])) for v in verts_raw],
                    normals=[(float(n[0]), float(n[1]), float(n[2])) for n in mesh_dict["normals"]],
                    uvs=[(float(u[0]), float(u[1])) for u in mesh_dict["uvs"]],
                    triangles=[(int(t[0]), int(t[1]), int(t[2]), int(t[3])) for t in tris_raw],
                    materials=materials,
                )
            )
            atomics.append(RWAtomic(frame_index=frame_idx, geometry_index=geom_idx))

        return RWClump(
            frames=frames,
            geometries=geometries,
            atomics=atomics,
            rw_version=RW_VERSION_GTASA,
        )

    def _run_pipeline(
        self,
        job_id: str,
        job_dir: Path,
        image_path: Path,
        model_name: str,
        car_preset: CarPreset,
        texture_compression: TextureCompression,
    ) -> None:
        current_stage = PipelineStage.TRIPOSR
        try:
            # Stage A: TripoSR
            self._update(job_id, PipelineStage.TRIPOSR, 15, "Running TripoSR image-to-3D reconstruction...")
            raw_obj = run_triposr(
                image_path=image_path,
                output_dir=job_dir,
                on_log=lambda msg: self._update(job_id, PipelineStage.TRIPOSR, 25, msg),
            )

            # Stage B & C: Blender Headless Clean + Decimate + Split Parts
            current_stage = PipelineStage.BLENDER_CLEAN
            self._update(
                job_id,
                PipelineStage.BLENDER_CLEAN,
                40,
                "Running headless Blender: cleaning mesh, decimating <12k tris, orienting to GTA SA (Y+, Z+)...",
            )

            template_frames, template_pivots = self._extract_template_pivots()
            template_json_path = job_dir / "template_pivots.json"
            template_json_path.write_text(json.dumps(template_pivots), encoding="utf-8")

            blender_script = Path(__file__).resolve().parent / "blender_process.py"
            if not shutil.which(BLENDER_BIN) and not Path(BLENDER_BIN).exists():
                raise PipelineStepError(
                    f"Blender executable not found ('{BLENDER_BIN}'). Install Blender 4.x or set BLENDER_BIN."
                )

            cmd = [
                BLENDER_BIN,
                "--background",
                "--python",
                str(blender_script),
                "--",
                "--input",
                str(raw_obj),
                "--output-dir",
                str(job_dir),
                "--preset",
                car_preset.value,
                "--target-tris",
                "6800",
                "--template-json",
                str(template_json_path),
            ]
            proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
            if proc.returncode != 0:
                stderr_tail = (proc.stderr or proc.stdout or "").strip()[-600:]
                raise PipelineStepError(f"Headless Blender failed (exit {proc.returncode}): {stderr_tail}")

            parts_json_path = job_dir / "parts_export.json"
            if not parts_json_path.exists():
                raise PipelineStepError("Blender completed without producing parts_export.json.")

            current_stage = PipelineStage.PART_SPLIT
            self._update(
                job_id,
                PipelineStage.PART_SPLIT,
                58,
                "Mapping split parts (chassis, 4 wheels, doors, bonnet, boot, bumpers) to template hierarchy...",
            )
            parts_data = json.loads(parts_json_path.read_text(encoding="utf-8"))

            # Stage D: Texture Resize + Material Cap + Compression
            current_stage = PipelineStage.TEXTURE_PREP
            self._update(
                job_id,
                PipelineStage.TEXTURE_PREP,
                70,
                "Resizing textures to <=512x512 POT and encoding mobile blocks...",
            )
            texture_files: Dict[str, Path] = {}
            for png in sorted(job_dir.glob("*.png")):
                if png.stem != "reference":
                    texture_files[png.stem] = png
            if not texture_files:
                raise PipelineStepError("No baked diffuse textures found after Blender UV pass.")

            txd_entries, tex_warnings = prepare_mobile_textures(
                texture_files,
                preferred_compression=texture_compression.value,
            )

            # Stage E: RenderWare DFF Export (0x1803FFFF)
            current_stage = PipelineStage.EXPORT_DFF
            self._update(job_id, PipelineStage.EXPORT_DFF, 82, "Writing RenderWare 0x1803FFFF DFF...")
            dff_path = job_dir / f"{model_name}.dff"
            clump = self._assemble_clump_from_parts(parts_data, template_frames)
            write_dff(clump, dff_path)

            # Stage F: RenderWare TXD Export
            current_stage = PipelineStage.EXPORT_TXD
            self._update(job_id, PipelineStage.EXPORT_TXD, 90, "Writing mobile-compatible RenderWare TXD...")
            txd_path = job_dir / f"{model_name}.txd"
            write_txd(txd_entries, txd_path, rw_version=RW_VERSION_GTASA)

            # Stage G: Validation
            current_stage = PipelineStage.VALIDATE
            self._update(job_id, PipelineStage.VALIDATE, 96, "Validating DFF/TXD triangles, frames, pivots & textures...")
            report = validate_dff_txd(dff_path, txd_path, extra_warnings=tex_warnings)

            report_path = job_dir / "validation_report.json"
            report_path.write_text(report.model_dump_json(indent=2), encoding="utf-8")

            if not report.passed:
                raise PipelineStepError("Validation failed: " + "; ".join(report.errors))

            bundle_path = job_dir / f"{model_name}_gtasa.zip"
            with zipfile.ZipFile(bundle_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
                zf.write(dff_path, arcname=dff_path.name)
                zf.write(txd_path, arcname=txd_path.name)
                zf.write(report_path, arcname="validation_report.json")

            with self._lock:
                job = self._jobs[job_id]
                job.validation = report
                job.dff_filename = dff_path.name
                job.txd_filename = txd_path.name

            self._update(job_id, PipelineStage.COMPLETED, 100, f"Ready: {dff_path.name} + {txd_path.name}")

        except PipelineStepError as exc:
            self._fail(job_id, current_stage, str(exc))
        except Exception as exc:
            self._fail(job_id, current_stage, f"Unexpected pipeline error: {exc}")


job_manager = JobManager()

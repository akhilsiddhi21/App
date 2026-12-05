from __future__ import annotations

import shutil
from pathlib import Path

from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse

from app.config import BLENDER_BIN, DEFAULT_TEMPLATE_DFF, PVRTEX_TOOL_BIN
from app.models import (
    CarPreset,
    HealthResponse,
    JobCreateResponse,
    JobStatusResponse,
    TextureCompression,
    VehicleType,
)
from app.pipeline.orchestrator import job_manager
from app.pipeline.triposr_runner import is_cuda_available, is_triposr_available

app = FastAPI(
    title="DFF Maker Backend",
    description="Converts car reference photos to GTA San Andreas Android DFF + TXD mods.",
    version="1.0.0",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.get("/health", response_model=HealthResponse)
def health_check() -> HealthResponse:
    blender_ok = bool(shutil.which(BLENDER_BIN) or Path(BLENDER_BIN).exists())
    return HealthResponse(
        status="ok",
        blender_available=blender_ok,
        blender_path=BLENDER_BIN,
        triposr_available=is_triposr_available(),
        cuda_available=is_cuda_available(),
        pvrtextool_available=bool(PVRTEX_TOOL_BIN),
        template_dff_present=DEFAULT_TEMPLATE_DFF.exists(),
    )


@app.post("/generate", response_model=JobCreateResponse)
async def generate_mod(
    image: UploadFile = File(...),
    vehicle_type: VehicleType = Form(VehicleType.CAR),
    car_preset: CarPreset = Form(CarPreset.SEDAN),
    model_name: str = Form("custom_car"),
    texture_compression: TextureCompression = Form(TextureCompression.DXT),
) -> JobCreateResponse:
    if not image.content_type or not image.content_type.startswith("image/"):
        raise HTTPException(status_code=400, detail="Uploaded file must be an image (PNG/JPEG/WebP).")

    raw_bytes = await image.read()
    if len(raw_bytes) < 128:
        raise HTTPException(status_code=400, detail="Uploaded image file is empty or corrupted.")

    job = job_manager.create_job(
        image_bytes=raw_bytes,
        original_filename=image.filename or "car.png",
        vehicle_type=vehicle_type,
        car_preset=car_preset,
        model_name=model_name,
        texture_compression=texture_compression,
    )
    return JobCreateResponse(
        job_id=job.job_id,
        status=job.status,
        model_name=job.model_name,
        vehicle_type=job.vehicle_type,
    )


@app.get("/status/{job_id}", response_model=JobStatusResponse)
def get_job_status(job_id: str) -> JobStatusResponse:
    job = job_manager.get_job(job_id)
    if not job:
        raise HTTPException(status_code=404, detail=f"Job '{job_id}' not found.")
    return job


@app.get("/result/{job_id}")
def download_result_bundle(job_id: str) -> FileResponse:
    job = job_manager.get_job(job_id)
    if not job:
        raise HTTPException(status_code=404, detail=f"Job '{job_id}' not found.")
    if job.error:
        raise HTTPException(status_code=409, detail=job.error)

    bundle = job_manager.get_bundle_path(job_id)
    if not bundle:
        raise HTTPException(status_code=409, detail="Job has not completed yet.")

    return FileResponse(
        path=bundle,
        media_type="application/zip",
        filename=bundle.name,
    )


@app.get("/result/{job_id}/dff")
def download_dff_only(job_id: str) -> FileResponse:
    path = job_manager.get_artifact_path(job_id, "dff")
    if not path:
        raise HTTPException(status_code=404, detail="DFF output not available for this job.")
    return FileResponse(path=path, media_type="application/octet-stream", filename=path.name)


@app.get("/result/{job_id}/txd")
def download_txd_only(job_id: str) -> FileResponse:
    path = job_manager.get_artifact_path(job_id, "txd")
    if not path:
        raise HTTPException(status_code=404, detail="TXD output not available for this job.")
    return FileResponse(path=path, media_type="application/octet-stream", filename=path.name)

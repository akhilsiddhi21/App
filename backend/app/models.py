from __future__ import annotations

from enum import Enum
from typing import Dict, List, Optional
from pydantic import BaseModel, Field


class VehicleType(str, Enum):
    CAR = "car"


class CarPreset(str, Enum):
    SEDAN = "sedan"
    COUPE = "coupe"
    SUV = "suv"


class TextureCompression(str, Enum):
    DXT = "dxt"
    PVR = "pvr"
    RGBA32 = "rgba32"


class PipelineStage(str, Enum):
    QUEUED = "queued"
    TRIPOSR = "triposr"
    BLENDER_CLEAN = "blender_clean"
    PART_SPLIT = "part_split"
    TEXTURE_PREP = "texture_prep"
    EXPORT_DFF = "export_dff"
    EXPORT_TXD = "export_txd"
    VALIDATE = "validate"
    COMPLETED = "completed"
    FAILED = "failed"


class StageLog(BaseModel):
    stage: PipelineStage
    message: str
    progress: int


class WheelPivotInfo(BaseModel):
    name: str
    x: float
    y: float
    z: float


class ValidationReport(BaseModel):
    passed: bool
    rw_version: str = "0x1803FFFF"
    triangle_count: int
    max_triangles: int = 12000
    material_count: int
    max_materials: int = 5
    texture_count: int
    max_texture_dimension: int
    texture_sizes: Dict[str, str] = Field(default_factory=dict)
    texture_formats: Dict[str, str] = Field(default_factory=dict)
    frame_names: List[str] = Field(default_factory=list)
    missing_frames: List[str] = Field(default_factory=list)
    wheel_pivots: List[WheelPivotInfo] = Field(default_factory=list)
    dff_size_bytes: int = 0
    txd_size_bytes: int = 0
    warnings: List[str] = Field(default_factory=list)
    errors: List[str] = Field(default_factory=list)


class JobCreateResponse(BaseModel):
    job_id: str
    status: PipelineStage
    model_name: str
    vehicle_type: VehicleType


class JobStatusResponse(BaseModel):
    job_id: str
    status: PipelineStage
    progress: int
    message: str
    model_name: str
    vehicle_type: VehicleType
    car_preset: CarPreset = CarPreset.SEDAN
    error: Optional[str] = None
    logs: List[StageLog] = Field(default_factory=list)
    validation: Optional[ValidationReport] = None
    dff_filename: Optional[str] = None
    txd_filename: Optional[str] = None


class HealthResponse(BaseModel):
    status: str
    blender_available: bool
    blender_path: str
    triposr_available: bool
    cuda_available: bool
    pvrtextool_available: bool
    template_dff_present: bool

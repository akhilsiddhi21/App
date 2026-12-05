# DFF Maker Backend Setup Guide

The backend runs **FastAPI**, **TripoSR** (image-to-3D mesh), **Headless Blender 4.2+**, and custom **RenderWare `0x1803FFFF` DFF/TXD writers**.

---

## 1. Local Setup (Linux / macOS / WSL2)

### Prerequisites
- Python 3.10 or 3.11
- **Blender 4.2 LTS** (or Blender 3.6+) installed and available on `PATH` (or set `BLENDER_BIN`)
- NVIDIA GPU with CUDA 12.1+ recommended (CPU works for testing, ~2–4 min per mesh; GPU takes ~5–12 seconds)
- *(Optional)* PowerVR `PVRTexToolCLI` on `PATH` if you want native `.pvr` PVRTC4 block compression in addition to the built-in DXT1/DXT5 encoder

### Installation

```bash
cd backend
python3 -m venv .venv
source .venv/bin/activate

# 1. Install PyTorch (choose CUDA 12.1 or CPU wheel)
pip install torch torchvision --index-url https://download.pytorch.org/whl/cu121

# 2. Install backend requirements
pip install -r requirements.txt

# 3. Clone TripoSR repository (for tsr.system.TSR)
git clone https://github.com/VAST-AI-Research/TripoSR.git /opt/TripoSR
export PYTHONPATH="$(pwd):/opt/TripoSR"

# 4. Generate (or replace) the GTA SA reference car template DFF
python3 scripts/create_template_dff.py

# 5. Start the FastAPI server
uvicorn app.main:app --host 0.0.0.0 --port 8000
```

Verify the server is healthy:
```bash
curl http://127.0.0.1:8000/health
```

---

## 2. Cloud GPU Deployment (RunPod / Vast.ai / Lambda / EC2)

Use the included `backend/Dockerfile` which bundles Ubuntu 22.04 + CUDA 12.1 + Headless Blender 4.2.3 + TripoSR + FastAPI.

### Build and Run with Docker + NVIDIA Container Toolkit

```bash
cd backend
docker build -t dff-maker-backend:latest .
docker run --gpus all -p 8000:8000 \
  -v $(pwd)/jobs:/app/jobs \
  dff-maker-backend:latest
```

### Pre-warming HuggingFace TripoSR Weights
On first job execution, `stabilityai/TripoSR` weights (~1.5 GB) are downloaded from HuggingFace Hub. To pre-cache weights in a persistent volume:
```bash
export HF_HOME=/workspace/hf_cache
```
Mount `/workspace/hf_cache` so container restarts do not re-download the checkpoint.

---

## 3. API Endpoints

| Method | Path | Description |
| :--- | :--- | :--- |
| `GET` | `/health` | Checks Blender, TripoSR, CUDA GPU, PVRTexToolCLI, and `template_car.dff`. |
| `POST` | `/generate` | Multipart form (`image`, `vehicle_type=car`, `car_preset`, `model_name`, `texture_compression`). Returns `job_id`. |
| `GET` | `/status/{job_id}` | Returns current pipeline stage, percentage, live logs, error details, and `ValidationReport`. |
| `GET` | `/result/{job_id}` | Downloads `<model_name>_gtasa.zip` containing `.dff`, `.txd`, and `validation_report.json`. |
| `GET` | `/result/{job_id}/dff` | Downloads only `<model_name>.dff`. |
| `GET` | `/result/{job_id}/txd` | Downloads only `<model_name>.txd`. |

---

## 4. Running Backend Unit Tests

```bash
cd backend
pytest tests/test_rw_pipeline.py -v
```

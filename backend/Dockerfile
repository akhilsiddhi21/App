# GPU-ready Dockerfile for DFF Maker Backend (FastAPI + TripoSR + Blender)
FROM nvidia/cuda:12.1.1-runtime-ubuntu22.04

ENV DEBIAN_FRONTEND=noninteractive \
    PYTHONUNBUFFERED=1 \
    BLENDER_BIN=/opt/blender/blender

RUN apt-get update && apt-get install -y --no-install-recommends \
    python3 python3-pip python3-dev \
    wget xz-utils git libgl1 libglib2.0-0 libxi6 libxrender1 libxkbcommon0 libsm6 libxext6 \
    && rm -rf /var/lib/apt/lists/*

# Install headless Blender 4.2 LTS
RUN wget -q https://download.blender.org/release/Blender4.2/blender-4.2.3-linux-x64.tar.xz -O /tmp/blender.tar.xz \
    && mkdir -p /opt/blender \
    && tar -xf /tmp/blender.tar.xz -C /opt/blender --strip-components=1 \
    && rm /tmp/blender.tar.xz

WORKDIR /app
COPY requirements.txt .
RUN pip3 install --no-cache-dir -r requirements.txt

# Install TripoSR source package if not bundled
RUN git clone --depth 1 https://github.com/VAST-AI-Research/TripoSR.git /opt/TripoSR || true
ENV PYTHONPATH="/app:/opt/TripoSR"

COPY . /app
RUN python3 scripts/create_template_dff.py

EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]

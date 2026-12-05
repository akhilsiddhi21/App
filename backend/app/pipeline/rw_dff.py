from __future__ import annotations

import math
import struct
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, List, Optional, Tuple

from app.config import RW_VERSION_GTASA

# RenderWare Section IDs
RW_STRUCT = 0x0001
RW_STRING = 0x0002
RW_EXTENSION = 0x0003
RW_TEXTURE = 0x0006
RW_MATERIAL = 0x0007
RW_MATERIAL_LIST = 0x0008
RW_FRAME_LIST = 0x000E
RW_GEOMETRY = 0x000F
RW_CLUMP = 0x0010
RW_ATOMIC = 0x0014
RW_GEOMETRY_LIST = 0x001A
RW_BIN_MESH_PLG = 0x050E
RW_FRAME_NAME = 0x0253F2FE

# Geometry Flags
RP_GEOM_TRISTRIP = 0x00000001
RP_GEOM_POSITIONS = 0x00000002
RP_GEOM_TEXTURED = 0x00000004
RP_GEOM_PRELIT = 0x00000008
RP_GEOM_NORMALS = 0x00000010
RP_GEOM_LIGHT = 0x00000020
RP_GEOM_MODULATE_COLOR = 0x00000040
RP_GEOM_TEXTURED2 = 0x00000080

# Atomic Flags
RP_ATOMIC_COLLISION = 0x01
RP_ATOMIC_RENDER = 0x04


@dataclass
class RWFrame:
    name: str
    rotation: Tuple[float, ...] = (1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
    position: Tuple[float, float, float] = (0.0, 0.0, 0.0)
    parent_index: int = -1
    matrix_flags: int = 3


@dataclass
class RWMaterial:
    name: str
    color: Tuple[int, int, int, int] = (255, 255, 255, 255)
    texture_name: Optional[str] = None
    mask_name: str = ""
    ambient: float = 1.0
    specular: float = 0.35
    diffuse: float = 1.0


@dataclass
class RWGeometry:
    vertices: List[Tuple[float, float, float]]
    normals: List[Tuple[float, float, float]]
    uvs: List[Tuple[float, float]]
    triangles: List[Tuple[int, int, int, int]]  # (v1, v2, v3, mat_idx)
    materials: List[RWMaterial]
    vertex_colors: Optional[List[Tuple[int, int, int, int]]] = None


@dataclass
class RWAtomic:
    frame_index: int
    geometry_index: int
    flags: int = RP_ATOMIC_COLLISION | RP_ATOMIC_RENDER


@dataclass
class RWClump:
    frames: List[RWFrame] = field(default_factory=list)
    geometries: List[RWGeometry] = field(default_factory=list)
    atomics: List[RWAtomic] = field(default_factory=list)
    rw_version: int = RW_VERSION_GTASA


def _pack_chunk(section_type: int, payload: bytes, rw_version: int = RW_VERSION_GTASA) -> bytes:
    return struct.pack("<III", section_type, len(payload), rw_version) + payload


def _pack_rw_string(text: str, rw_version: int = RW_VERSION_GTASA) -> bytes:
    raw = text.encode("ascii", errors="replace") + b"\x00"
    pad_len = (4 - (len(raw) % 4)) % 4
    return _pack_chunk(RW_STRING, raw + (b"\x00" * pad_len), rw_version)


def _compute_bounding_sphere(vertices: List[Tuple[float, float, float]]) -> Tuple[float, float, float, float]:
    if not vertices:
        return (0.0, 0.0, 0.0, 1.0)
    xs = [v[0] for v in vertices]
    ys = [v[1] for v in vertices]
    zs = [v[2] for v in vertices]
    cx = (min(xs) + max(xs)) * 0.5
    cy = (min(ys) + max(ys)) * 0.5
    cz = (min(zs) + max(zs)) * 0.5
    radius = max(
        math.sqrt((v[0] - cx) ** 2 + (v[1] - cy) ** 2 + (v[2] - cz) ** 2)
        for v in vertices
    )
    return (cx, cy, cz, max(radius, 0.05))


def write_dff(clump: RWClump, output_path: Path) -> None:
    rw_ver = clump.rw_version

    # 1. Frame List
    frame_struct = bytearray()
    frame_struct += struct.pack("<I", len(clump.frames))
    for frame in clump.frames:
        rot = frame.rotation if len(frame.rotation) == 9 else (1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        frame_struct += struct.pack("<9f", *rot)
        frame_struct += struct.pack("<3f", *frame.position)
        frame_struct += struct.pack("<iI", frame.parent_index, frame.matrix_flags)

    frame_list_payload = bytearray()
    frame_list_payload += _pack_chunk(RW_STRUCT, bytes(frame_struct), rw_ver)
    for frame in clump.frames:
        name_bytes = frame.name.encode("ascii", errors="replace")
        frame_name_chunk = _pack_chunk(RW_FRAME_NAME, name_bytes, rw_ver)
        frame_list_payload += _pack_chunk(RW_EXTENSION, frame_name_chunk, rw_ver)
    frame_list_chunk = _pack_chunk(RW_FRAME_LIST, bytes(frame_list_payload), rw_ver)

    # 2. Geometry List
    geom_list_payload = bytearray()
    geom_list_payload += _pack_chunk(RW_STRUCT, struct.pack("<I", len(clump.geometries)), rw_ver)

    for geom in clump.geometries:
        num_verts = len(geom.vertices)
        num_tris = len(geom.triangles)
        flags = (
            RP_GEOM_POSITIONS
            | RP_GEOM_TEXTURED
            | RP_GEOM_PRELIT
            | RP_GEOM_NORMALS
            | RP_GEOM_LIGHT
            | RP_GEOM_MODULATE_COLOR
        )

        geom_struct = bytearray()
        geom_struct += struct.pack("<IIII", flags, num_tris, num_verts, 1)

        # Prelit RGBA
        colors = geom.vertex_colors if geom.vertex_colors and len(geom.vertex_colors) == num_verts else None
        if colors:
            for r, g, b, a in colors:
                geom_struct += struct.pack("<4B", r & 0xFF, g & 0xFF, b & 0xFF, a & 0xFF)
        else:
            geom_struct += b"\xFF\xFF\xFF\xFF" * num_verts

        # UV coordinates (flip V for RenderWare D3D/OpenGL convention)
        uvs = geom.uvs if len(geom.uvs) == num_verts else [(0.0, 0.0)] * num_verts
        for u, v in uvs:
            geom_struct += struct.pack("<2f", float(u), float(1.0 - v))

        # Triangles: RenderWare packs (vertex2, vertex1, material_id, vertex3)
        for v1, v2, v3, mat_id in geom.triangles:
            geom_struct += struct.pack("<4H", v2 & 0xFFFF, v1 & 0xFFFF, mat_id & 0xFFFF, v3 & 0xFFFF)

        # MorphTarget 0
        cx, cy, cz, radius = _compute_bounding_sphere(geom.vertices)
        geom_struct += struct.pack("<4fII", cx, cy, cz, radius, 1 if num_verts > 0 else 0, 1 if num_verts > 0 else 0)

        for x, y, z in geom.vertices:
            geom_struct += struct.pack("<3f", float(x), float(y), float(z))

        normals = geom.normals if len(geom.normals) == num_verts else [(0.0, 0.0, 1.0)] * num_verts
        for nx, ny, nz in normals:
            geom_struct += struct.pack("<3f", float(nx), float(ny), float(nz))

        # Material List
        mats = geom.materials or [RWMaterial(name="default_mat")]
        mat_list_payload = bytearray()
        mat_list_struct = struct.pack("<I", len(mats)) + struct.pack(f"<{len(mats)}i", *([-1] * len(mats)))
        mat_list_payload += _pack_chunk(RW_STRUCT, mat_list_struct, rw_ver)

        for mat in mats:
            is_textured = 1 if mat.texture_name else 0
            r, g, b, a = mat.color
            mat_struct = struct.pack(
                "<I4BII3f",
                0,
                r & 0xFF,
                g & 0xFF,
                b & 0xFF,
                a & 0xFF,
                1,
                is_textured,
                float(mat.ambient),
                float(mat.specular),
                float(mat.diffuse),
            )
            mat_payload = bytearray()
            mat_payload += _pack_chunk(RW_STRUCT, mat_struct, rw_ver)
            if is_textured and mat.texture_name:
                tex_struct = struct.pack("<HH", 0x1106, 0x0101)
                tex_payload = (
                    _pack_chunk(RW_STRUCT, tex_struct, rw_ver)
                    + _pack_rw_string(mat.texture_name[:31], rw_ver)
                    + _pack_rw_string(mat.mask_name[:31], rw_ver)
                    + _pack_chunk(RW_EXTENSION, b"", rw_ver)
                )
                mat_payload += _pack_chunk(RW_TEXTURE, tex_payload, rw_ver)
            mat_payload += _pack_chunk(RW_EXTENSION, b"", rw_ver)
            mat_list_payload += _pack_chunk(RW_MATERIAL, bytes(mat_payload), rw_ver)

        mat_list_chunk = _pack_chunk(RW_MATERIAL_LIST, bytes(mat_list_payload), rw_ver)

        # BinMesh PLG inside Geometry Extension
        splits: Dict[int, List[int]] = {}
        for v1, v2, v3, mat_id in geom.triangles:
            splits.setdefault(mat_id, []).extend([v1, v2, v3])

        total_indices = sum(len(idxs) for idxs in splits.values())
        binmesh = bytearray()
        binmesh += struct.pack("<III", 0, len(splits), total_indices)
        for mat_id, idxs in sorted(splits.items()):
            binmesh += struct.pack("<II", len(idxs), mat_id)
            if idxs:
                binmesh += struct.pack(f"<{len(idxs)}I", *idxs)

        geom_ext = _pack_chunk(RW_EXTENSION, _pack_chunk(RW_BIN_MESH_PLG, bytes(binmesh), rw_ver), rw_ver)

        geom_payload = _pack_chunk(RW_STRUCT, bytes(geom_struct), rw_ver) + mat_list_chunk + geom_ext
        geom_list_payload += _pack_chunk(RW_GEOMETRY, geom_payload, rw_ver)

    geom_list_chunk = _pack_chunk(RW_GEOMETRY_LIST, bytes(geom_list_payload), rw_ver)

    # 3. Atomics
    atomics_bytes = bytearray()
    for atomic in clump.atomics:
        atomic_struct = struct.pack("<4I", atomic.frame_index, atomic.geometry_index, atomic.flags, 0)
        atomic_payload = _pack_chunk(RW_STRUCT, atomic_struct, rw_ver) + _pack_chunk(RW_EXTENSION, b"", rw_ver)
        atomics_bytes += _pack_chunk(RW_ATOMIC, atomic_payload, rw_ver)

    # 4. Clump wrapper
    clump_struct = _pack_chunk(RW_STRUCT, struct.pack("<3I", len(clump.atomics), 0, 0), rw_ver)
    clump_payload = clump_struct + frame_list_chunk + geom_list_chunk + bytes(atomics_bytes) + _pack_chunk(RW_EXTENSION, b"", rw_ver)
    final_bytes = _pack_chunk(RW_CLUMP, clump_payload, rw_ver)

    output_path.parent.mkdir(parents=True, exist_ok=True)
    output_path.write_bytes(final_bytes)


# ---------------------------------------------------------------------------
# RenderWare DFF Reader (for Template Extraction & Round-Trip Validation)
# ---------------------------------------------------------------------------

@dataclass
class ParsedDFFSummary:
    rw_version: int
    frames: List[RWFrame]
    total_triangles: int
    total_vertices: int
    material_names: List[str]
    texture_names: List[str]
    atomic_count: int


def _iter_chunks(data: bytes, start: int, end: int):
    pos = start
    while pos + 12 <= end:
        sec_type, sec_size, sec_ver = struct.unpack_from("<III", data, pos)
        payload_start = pos + 12
        payload_end = min(payload_start + sec_size, end)
        yield sec_type, sec_ver, payload_start, payload_end
        pos = payload_start + sec_size


def read_dff_summary(dff_path: Path) -> ParsedDFFSummary:
    data = dff_path.read_bytes()
    if len(data) < 12:
        raise ValueError(f"DFF file too small: {dff_path}")

    clump_type, clump_size, clump_ver = struct.unpack_from("<III", data, 0)
    if clump_type != RW_CLUMP:
        raise ValueError(f"Invalid DFF root chunk 0x{clump_type:04X}; expected RW_CLUMP (0x0010)")

    clump_end = min(12 + clump_size, len(data))
    frames: List[RWFrame] = []
    total_tris = 0
    total_verts = 0
    mat_names: List[str] = []
    tex_names: List[str] = []
    atomic_count = 0

    for sec_type, _, p_start, p_end in _iter_chunks(data, 12, clump_end):
        if sec_type == RW_FRAME_LIST:
            frame_ext_idx = 0
            for sub_type, _, s_start, s_end in _iter_chunks(data, p_start, p_end):
                if sub_type == RW_STRUCT and s_end - s_start >= 4:
                    count = struct.unpack_from("<I", data, s_start)[0]
                    offset = s_start + 4
                    for idx in range(count):
                        if offset + 56 > s_end:
                            break
                        rot = struct.unpack_from("<9f", data, offset)
                        pos = struct.unpack_from("<3f", data, offset + 36)
                        parent_idx, mat_flags = struct.unpack_from("<iI", data, offset + 48)
                        frames.append(
                            RWFrame(
                                name=f"frame_{idx}",
                                rotation=rot,
                                position=pos,
                                parent_index=parent_idx,
                                matrix_flags=mat_flags,
                            )
                        )
                        offset += 56
                elif sub_type == RW_EXTENSION:
                    for ext_type, _, e_start, e_end in _iter_chunks(data, s_start, s_end):
                        if ext_type == RW_FRAME_NAME and frame_ext_idx < len(frames):
                            raw_name = data[e_start:e_end].split(b"\x00", 1)[0]
                            frames[frame_ext_idx].name = raw_name.decode("ascii", errors="replace")
                    frame_ext_idx += 1

        elif sec_type == RW_GEOMETRY_LIST:
            for g_type, _, g_start, g_end in _iter_chunks(data, p_start, p_end):
                if g_type == RW_GEOMETRY:
                    for sub_type, _, s_start, s_end in _iter_chunks(data, g_start, g_end):
                        if sub_type == RW_STRUCT and s_end - s_start >= 16:
                            _, n_tris, n_verts, _ = struct.unpack_from("<4I", data, s_start)
                            total_tris += n_tris
                            total_verts += n_verts
                        elif sub_type == RW_MATERIAL_LIST:
                            for m_type, _, m_start, m_end in _iter_chunks(data, s_start, s_end):
                                if m_type == RW_MATERIAL:
                                    mat_names.append(f"mat_{len(mat_names)}")
                                    for ms_type, _, ms_start, ms_end in _iter_chunks(data, m_start, m_end):
                                        if ms_type == RW_TEXTURE:
                                            strings_found = []
                                            for t_type, _, t_start, t_end in _iter_chunks(data, ms_start, ms_end):
                                                if t_type == RW_STRING:
                                                    txt = data[t_start:t_end].split(b"\x00", 1)[0].decode("ascii", errors="replace")
                                                    strings_found.append(txt)
                                            if strings_found and strings_found[0]:
                                                tex_names.append(strings_found[0])

        elif sec_type == RW_ATOMIC:
            atomic_count += 1

    return ParsedDFFSummary(
        rw_version=clump_ver,
        frames=frames,
        total_triangles=total_tris,
        total_vertices=total_verts,
        material_names=mat_names,
        texture_names=list(dict.fromkeys(tex_names)),
        atomic_count=atomic_count,
    )

from __future__ import annotations

import struct
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Tuple

from app.config import RW_VERSION_GTASA

RW_STRUCT = 0x0001
RW_EXTENSION = 0x0003
RW_TEXTURE_NATIVE = 0x0015
RW_TEX_DICTIONARY = 0x0016

PLATFORM_D3D9 = 9
DEVICE_D3D9 = 2

# Raster format flags
RASTER_FORMAT_565 = 0x0200
RASTER_FORMAT_1555 = 0x0300
RASTER_FORMAT_8888 = 0x0500
RASTER_FORMAT_888 = 0x0600
RASTER_FLAG_MIPMAP = 0x2000
RASTER_FLAG_AUTO_MIPMAP = 0x1000

D3DFMT_A8R8G8B8 = 21


@dataclass
class TXDTextureEntry:
    name: str
    alpha_name: str
    width: int
    height: int
    compression: str  # "DXT1", "DXT5", "PVRTC4", "RGBA32"
    mipmaps: List[bytes]
    has_alpha: bool = False


def _pack_chunk(section_type: int, payload: bytes, rw_version: int = RW_VERSION_GTASA) -> bytes:
    return struct.pack("<III", section_type, len(payload), rw_version) + payload


def _pad32(text: str) -> bytes:
    raw = text.encode("ascii", errors="replace")[:31]
    return raw + b"\x00" * (32 - len(raw))


def write_txd(entries: List[TXDTextureEntry], output_path: Path, rw_version: int = RW_VERSION_GTASA) -> None:
    txd_payload = bytearray()
    txd_payload += _pack_chunk(RW_STRUCT, struct.pack("<HH", len(entries), DEVICE_D3D9), rw_version)

    for entry in entries:
        comp = entry.compression.upper()
        mipmap_count = max(1, len(entry.mipmaps))
        mip_flag = RASTER_FLAG_MIPMAP if mipmap_count > 1 else 0

        if comp == "DXT1":
            raster_format = RASTER_FORMAT_1555 | mip_flag if entry.has_alpha else RASTER_FORMAT_565 | mip_flag
            d3d_fourcc = b"DXT1"
            depth = 16
            comp_flags = 0x08 | (0x01 if entry.has_alpha else 0x00)
        elif comp == "DXT5":
            raster_format = RASTER_FORMAT_8888 | mip_flag
            d3d_fourcc = b"DXT5"
            depth = 32
            comp_flags = 0x08 | 0x01
        elif comp == "PVRTC4":
            # PowerVR compressed payload stored with PVR4 FourCC marker for mobile tools
            raster_format = (RASTER_FORMAT_8888 if entry.has_alpha else RASTER_FORMAT_565) | mip_flag
            d3d_fourcc = b"PVR4"
            depth = 16
            comp_flags = 0x08 | (0x01 if entry.has_alpha else 0x00)
        else:
            # Uncompressed BGRA32 fallback
            raster_format = RASTER_FORMAT_8888 | mip_flag
            d3d_fourcc = struct.pack("<I", D3DFMT_A8R8G8B8)
            depth = 32
            comp_flags = 0x01 if entry.has_alpha else 0x00

        tex_struct = bytearray()
        tex_struct += struct.pack("<II", PLATFORM_D3D9, 0x00011106)
        tex_struct += _pad32(entry.name)
        tex_struct += _pad32(entry.alpha_name)
        tex_struct += struct.pack("<I", raster_format)
        tex_struct += d3d_fourcc
        tex_struct += struct.pack(
            "<HHBBBB",
            entry.width & 0xFFFF,
            entry.height & 0xFFFF,
            depth & 0xFF,
            mipmap_count & 0xFF,
            4,  # rasterType = 4 (normal texture)
            comp_flags & 0xFF,
        )

        for mip_bytes in entry.mipmaps:
            tex_struct += struct.pack("<I", len(mip_bytes))
            tex_struct += mip_bytes

        native_payload = (
            _pack_chunk(RW_STRUCT, bytes(tex_struct), rw_version)
            + _pack_chunk(RW_EXTENSION, b"", rw_version)
        )
        txd_payload += _pack_chunk(RW_TEXTURE_NATIVE, native_payload, rw_version)

    txd_payload += _pack_chunk(RW_EXTENSION, b"", rw_version)
    final_bytes = _pack_chunk(RW_TEX_DICTIONARY, bytes(txd_payload), rw_version)

    output_path.parent.mkdir(parents=True, exist_ok=True)
    output_path.write_bytes(final_bytes)


@dataclass
class ParsedTXDEntry:
    name: str
    width: int
    height: int
    depth: int
    mipmap_count: int
    format_tag: str
    data_bytes: int


@dataclass
class ParsedTXDSummary:
    rw_version: int
    textures: List[ParsedTXDEntry]


def read_txd_summary(txd_path: Path) -> ParsedTXDSummary:
    data = txd_path.read_bytes()
    if len(data) < 12:
        raise ValueError(f"TXD file too small: {txd_path}")

    sec_type, sec_size, rw_ver = struct.unpack_from("<III", data, 0)
    if sec_type != RW_TEX_DICTIONARY:
        raise ValueError(f"Invalid TXD root chunk 0x{sec_type:04X}; expected RW_TEX_DICTIONARY (0x0016)")

    end = min(12 + sec_size, len(data))
    pos = 12
    textures: List[ParsedTXDEntry] = []

    while pos + 12 <= end:
        sub_type, sub_size, _ = struct.unpack_from("<III", data, pos)
        sub_start = pos + 12
        sub_end = min(sub_start + sub_size, end)

        if sub_type == RW_TEXTURE_NATIVE:
            s_pos = sub_start
            while s_pos + 12 <= sub_end:
                inner_type, inner_size, _ = struct.unpack_from("<III", data, s_pos)
                inner_start = s_pos + 12
                if inner_type == RW_STRUCT and inner_size >= 88:
                    tex_name = data[inner_start + 8 : inner_start + 40].split(b"\x00", 1)[0].decode("ascii", errors="replace")
                    d3d_raw = data[inner_start + 76 : inner_start + 80]
                    width, height, depth, mip_count, _, _ = struct.unpack_from("<HHBBBB", data, inner_start + 80)
                    if d3d_raw in (b"DXT1", b"DXT3", b"DXT5", b"PVR4"):
                        fmt = d3d_raw.decode("ascii")
                    else:
                        fmt = "RGBA32"
                    first_mip_size = struct.unpack_from("<I", data, inner_start + 88)[0] if inner_size >= 92 else 0
                    textures.append(
                        ParsedTXDEntry(
                            name=tex_name,
                            width=width,
                            height=height,
                            depth=depth,
                            mipmap_count=mip_count,
                            format_tag=fmt,
                            data_bytes=first_mip_size,
                        )
                    )
                s_pos = inner_start + inner_size

        pos = sub_end

    return ParsedTXDSummary(rw_version=rw_ver, textures=textures)

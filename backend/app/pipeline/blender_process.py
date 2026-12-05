"""
Headless Blender script for DFF Maker.

Usage:
  blender --background --python blender_process.py -- \
      --input raw_mesh.obj \
      --output-dir job_out/ \
      --preset sedan \
      --target-tris 9200 \
      --template-json template_hierarchy.json
"""

from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path
from typing import Dict, List, Tuple

import bpy  # type: ignore
import bmesh  # type: ignore
from mathutils import Vector  # type: ignore


PRESET_DIMENSIONS = {
    # (width_x, length_y, height_z) in GTA San Andreas meters
    "sedan": (1.96, 4.55, 1.44),
    "coupe": (1.98, 4.38, 1.32),
    "suv": (2.08, 4.72, 1.78),
}


def clear_scene() -> None:
    bpy.ops.wm.read_factory_settings(use_empty=True)


def import_mesh(input_path: Path) -> bpy.types.Object:
    ext = input_path.suffix.lower()
    if ext == ".obj":
        bpy.ops.wm.obj_import(filepath=str(input_path))
    elif ext in (".glb", ".gltf"):
        bpy.ops.import_scene.gltf(filepath=str(input_path))
    elif ext == ".ply":
        bpy.ops.wm.ply_import(filepath=str(input_path))
    else:
        raise RuntimeError(f"Unsupported mesh extension: {ext}")

    mesh_objs = [obj for obj in bpy.context.scene.objects if obj.type == "MESH"]
    if not mesh_objs:
        raise RuntimeError("No mesh objects imported from TripoSR output.")

    bpy.ops.object.select_all(action="DESELECT")
    for obj in mesh_objs:
        obj.select_set(True)
    bpy.context.view_layer.objects.active = mesh_objs[0]
    if len(mesh_objs) > 1:
        bpy.ops.object.join()

    return bpy.context.view_layer.objects.active


def clean_and_orient_for_gtasa(obj: bpy.types.Object, preset: str) -> None:
    bpy.context.view_layer.objects.active = obj
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)

    # TripoSR typically outputs Y-up or Z-up depending on exporter; ensure longest horizontal axis is Y (forward)
    # and vertical axis is Z (up), matching GTA San Andreas vehicle coordinates.
    bm = bmesh.new()
    bm.from_mesh(obj.data)
    bmesh.ops.remove_doubles(bm, verts=bm.verts, dist=0.002)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(obj.data)
    bm.free()

    verts = [obj.matrix_world @ v.co for v in obj.data.vertices]
    if not verts:
        raise RuntimeError("Imported mesh has zero vertices.")

    xs = [v.x for v in verts]
    ys = [v.y for v in verts]
    zs = [v.z for v in verts]
    dx, dy, dz = max(xs) - min(xs), max(ys) - min(ys), max(zs) - min(zs)

    # Rotate if length is along X instead of Y
    if dx > dy * 1.15:
        obj.rotation_euler = (0.0, 0.0, math.radians(90.0))
        bpy.ops.object.transform_apply(location=False, rotation=True, scale=False)

    # Recompute bounds and scale uniformly/proportionally to GTA SA car dimensions
    verts = [obj.matrix_world @ v.co for v in obj.data.vertices]
    xs = [v.x for v in verts]
    ys = [v.y for v in verts]
    zs = [v.z for v in verts]
    min_x, max_x = min(xs), max(xs)
    min_y, max_y = min(ys), max(ys)
    min_z, max_z = min(zs), max(zs)

    cur_w = max(max_x - min_x, 1e-4)
    cur_l = max(max_y - min_y, 1e-4)
    cur_h = max(max_z - min_z, 1e-4)

    target_w, target_l, target_h = PRESET_DIMENSIONS.get(preset, PRESET_DIMENSIONS["sedan"])
    obj.scale = (target_w / cur_w, target_l / cur_l, target_h / cur_h)
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)

    # Center at GTA SA vehicle origin: X=0, Y=0, ground slightly below chassis center (Z_min = -0.58)
    verts = [obj.matrix_world @ v.co for v in obj.data.vertices]
    cx = (min(v.x for v in verts) + max(v.x for v in verts)) * 0.5
    cy = (min(v.y for v in verts) + max(v.y for v in verts)) * 0.5
    min_z = min(v.z for v in verts)
    obj.location = (-cx, -cy, -min_z - 0.58)
    bpy.ops.object.transform_apply(location=True, rotation=False, scale=False)


def decimate_under_budget(obj: bpy.types.Object, target_tris: int) -> None:
    bpy.context.view_layer.objects.active = obj
    # Ensure triangulated first
    bm = bmesh.new()
    bm.from_mesh(obj.data)
    bmesh.ops.triangulate(bm, faces=bm.faces)
    bm.to_mesh(obj.data)
    bm.free()

    cur_tris = len(obj.data.polygons)
    if cur_tris > target_tris:
        ratio = max(0.02, float(target_tris) / float(cur_tris))
        mod = obj.modifiers.new(name="GTA_Decimate", type="DECIMATE")
        mod.decimate_type = "COLLAPSE"
        mod.ratio = ratio
        mod.use_collapse_triangulate = True
        bpy.ops.object.modifier_apply(modifier=mod.name)

    # Final triangulation + normal cleanup
    bm = bmesh.new()
    bm.from_mesh(obj.data)
    bmesh.ops.triangulate(bm, faces=bm.faces)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(obj.data)
    bm.free()


def unwrap_and_bake_texture(obj: bpy.types.Object, output_dir: Path) -> str:
    bpy.context.view_layer.objects.active = obj
    if not obj.data.uv_layers:
        obj.data.uv_layers.new(name="UVMap")

    bpy.ops.object.mode_set(mode="EDIT")
    bpy.ops.mesh.select_all(action="SELECT")
    bpy.ops.uv.smart_project(angle_limit=math.radians(66.0), island_margin=0.02)
    bpy.ops.object.mode_set(mode="OBJECT")

    tex_name = "car_body_diff"
    tex_path = output_dir / f"{tex_name}.png"
    img = bpy.data.images.new(tex_name, width=512, height=512, alpha=False)

    # Ensure single base material <= 5 limit, using vertex colors if present
    obj.data.materials.clear()
    mat = bpy.data.materials.new(name="vehicle_body")
    mat.use_nodes = True
    nodes = mat.node_tree.nodes
    links = mat.node_tree.links
    nodes.clear()

    out_node = nodes.new("ShaderNodeOutputMaterial")
    bsdf = nodes.new("ShaderNodeBsdfPrincipled")
    tex_node = nodes.new("ShaderNodeTexImage")
    tex_node.image = img
    nodes.active = tex_node

    if obj.data.color_attributes:
        vcol = nodes.new("ShaderNodeVertexColor")
        vcol.layer_name = obj.data.color_attributes[0].name
        links.new(vcol.outputs["Color"], bsdf.inputs["Base Color"])
    else:
        bsdf.inputs["Base Color"].default_value = (0.72, 0.74, 0.78, 1.0)

    links.new(bsdf.outputs["BSDF"], out_node.inputs["Surface"])
    obj.data.materials.append(mat)

    try:
        bpy.context.scene.render.engine = "CYCLES"
        bpy.context.scene.cycles.device = "CPU"
        bpy.context.scene.cycles.samples = 4
        bpy.ops.object.bake(type="DIFFUSE", pass_filter={"COLOR"}, use_clear=True)
        img.filepath_raw = str(tex_path)
        img.file_format = "PNG"
        img.save()
    except Exception:
        # Fallback: generate clean 512x512 painted metallic gradient PNG if Cycles unavailable
        pixels = []
        for y in range(512):
            for x in range(512):
                pixels.extend([0.68, 0.71, 0.76, 1.0])
        img.pixels = pixels
        img.filepath_raw = str(tex_path)
        img.file_format = "PNG"
        img.save()

    return tex_name


def _classify_face(center: Vector, bounds: Tuple[float, float, float, float, float, float]) -> str:
    min_x, max_x, min_y, max_y, min_z, max_z = bounds
    w = max_x - min_x
    l = max_y - min_y
    h = max_z - min_z

    nx = (center.x - min_x) / max(w, 1e-4)  # 0=left, 1=right
    ny = (center.y - min_y) / max(l, 1e-4)  # 0=rear, 1=front
    nz = (center.z - min_z) / max(h, 1e-4)  # 0=bottom, 1=top

    # Wheels in lower 40% around front/rear wheel arches
    if nz < 0.42 and (nx < 0.28 or nx > 0.72):
        if 0.62 <= ny <= 0.88:
            return "wheel_lf_dummy" if nx < 0.5 else "wheel_rf_dummy"
        if 0.12 <= ny <= 0.38:
            return "wheel_lb_dummy" if nx < 0.5 else "wheel_rb_dummy"

    # Front & rear bumpers
    if ny > 0.87 and nz < 0.55:
        return "bumper_f_ok"
    if ny < 0.13 and nz < 0.58:
        return "bumper_r_ok"

    # Hood (bonnet) and Trunk (boot)
    if 0.60 <= ny <= 0.88 and 0.38 <= nz <= 0.72 and 0.18 <= nx <= 0.82:
        return "bonnet_ok"
    if 0.12 <= ny <= 0.34 and 0.42 <= nz <= 0.75 and 0.18 <= nx <= 0.82:
        return "boot_ok"

    # Left & Right front doors
    if 0.36 <= ny <= 0.64 and 0.22 <= nz <= 0.68:
        if nx < 0.22:
            return "door_lf_ok"
        if nx > 0.78:
            return "door_rf_ok"

    return "chassis"


def _extract_part_mesh(
    obj: bpy.types.Object,
    face_indices: List[int],
    pivot: Tuple[float, float, float],
    material_index: int = 0,
    dent_damage: bool = False,
) -> Dict:
    mesh = obj.data
    uv_layer = mesh.uv_layers.active.data if mesh.uv_layers.active else None

    vert_map: Dict[Tuple[int, Tuple[int, int]], int] = {}
    vertices: List[List[float]] = []
    normals: List[List[float]] = []
    uvs: List[List[float]] = []
    triangles: List[List[int]] = []

    px, py, pz = pivot
    for poly_idx in face_indices:
        poly = mesh.polygons[poly_idx]
        if len(poly.loop_indices) != 3:
            continue
        tri_verts = []
        for loop_idx in poly.loop_indices:
            loop = mesh.loops[loop_idx]
            v_idx = loop.vertex_index
            uv = uv_layer[loop_idx].uv if uv_layer else (0.0, 0.0)
            uv_key = (round(uv[0] * 10000), round(uv[1] * 10000))
            key = (v_idx, uv_key)
            if key not in vert_map:
                v = mesh.vertices[v_idx]
                lx = float(v.co.x - px)
                ly = float(v.co.y - py)
                lz = float(v.co.z - pz)
                if dent_damage:
                    # Subtle realistic deformation for _dam damage variants
                    lz -= 0.025 * abs(math.sin(lx * 7.0 + ly * 5.0))
                vert_map[key] = len(vertices)
                vertices.append([lx, ly, lz])
                normals.append([float(v.normal.x), float(v.normal.y), float(v.normal.z)])
                uvs.append([float(uv[0]), float(uv[1])])
            tri_verts.append(vert_map[key])
        triangles.append([tri_verts[0], tri_verts[1], tri_verts[2], material_index])

    return {
        "pivot": [px, py, pz],
        "vertices": vertices,
        "normals": normals,
        "uvs": uvs,
        "triangles": triangles,
    }


def _compute_wheel_pivot(
    obj: bpy.types.Object,
    face_indices: List[int],
    fallback: Tuple[float, float, float],
) -> Tuple[float, float, float]:
    if not face_indices:
        return fallback
    pts = []
    for f_idx in face_indices:
        for v_idx in obj.data.polygons[f_idx].vertices:
            pts.append(obj.data.vertices[v_idx].co)
    if not pts:
        return fallback
    cx = sum(p.x for p in pts) / len(pts)
    cy = sum(p.y for p in pts) / len(pts)
    cz = sum(p.z for p in pts) / len(pts)
    return (float(cx), float(cy), float(cz))


def _build_fallback_wheel_mesh(radius: float = 0.34, width: float = 0.24, mat_idx: int = 1) -> Dict:
    """Generates a clean low-poly 16-segment wheel centered at local (0,0,0) if wheel faces are sparse."""
    bm = bmesh.new()
    bmesh.ops.create_cone(
        bm,
        cap_ends=True,
        cap_tris=True,
        segments=16,
        radius1=radius,
        radius2=radius,
        depth=width,
    )
    # Rotate cylinder (created along Z) so axle runs along X axis (GTA SA convention)
    bmesh.ops.rotate(bm, verts=bm.verts, cent=(0, 0, 0), matrix=Vector((0, 0, 1)).rotation_difference(Vector((1, 0, 0))).to_matrix())
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.verts.ensure_lookup_table()
    bm.faces.ensure_lookup_table()

    verts = [[float(v.co.x), float(v.co.y), float(v.co.z)] for v in bm.verts]
    norms = [[float(v.normal.x), float(v.normal.y), float(v.normal.z)] for v in bm.verts]
    uvs = [[0.5 + float(v.co.y) * 0.4, 0.5 + float(v.co.z) * 0.4] for v in bm.verts]
    tris = [[f.verts[0].index, f.verts[1].index, f.verts[2].index, mat_idx] for f in bm.faces]
    bm.free()
    return {"pivot": [0.0, 0.0, 0.0], "vertices": verts, "normals": norms, "uvs": uvs, "triangles": tris}


def split_and_export_json(
    obj: bpy.types.Object,
    output_dir: Path,
    tex_name: str,
    template_pivots: Dict[str, Tuple[float, float, float]],
) -> Path:
    verts = [v.co for v in obj.data.vertices]
    bounds = (
        min(v.x for v in verts),
        max(v.x for v in verts),
        min(v.y for v in verts),
        max(v.y for v in verts),
        min(v.z for v in verts),
        max(v.z for v in verts),
    )

    buckets: Dict[str, List[int]] = {
        "chassis": [],
        "wheel_lf_dummy": [],
        "wheel_rf_dummy": [],
        "wheel_lb_dummy": [],
        "wheel_rb_dummy": [],
        "bonnet_ok": [],
        "boot_ok": [],
        "door_lf_ok": [],
        "door_rf_ok": [],
        "bumper_f_ok": [],
        "bumper_r_ok": [],
    }

    for poly_idx, poly in enumerate(obj.data.polygons):
        part_name = _classify_face(poly.center, bounds)
        buckets.setdefault(part_name, []).append(poly_idx)

    # Compute accurate wheel dummy pivots from actual wheel cluster geometry (with symmetric fallback)
    min_x, max_x, min_y, max_y, min_z, _ = bounds
    default_track = max(abs(min_x), abs(max_x)) * 0.84
    default_wb_f = max_y * 0.58
    default_wb_r = min_y * 0.58
    default_wheel_z = min_z + 0.34

    wheel_pivots = {
        "wheel_lf_dummy": _compute_wheel_pivot(obj, buckets["wheel_lf_dummy"], (-default_track, default_wb_f, default_wheel_z)),
        "wheel_rf_dummy": _compute_wheel_pivot(obj, buckets["wheel_rf_dummy"], (default_track, default_wb_f, default_wheel_z)),
        "wheel_lb_dummy": _compute_wheel_pivot(obj, buckets["wheel_lb_dummy"], (-default_track, default_wb_r, default_wheel_z)),
        "wheel_rb_dummy": _compute_wheel_pivot(obj, buckets["wheel_rb_dummy"], (default_track, default_wb_r, default_wheel_z)),
    }

    # Symmetrize wheel axle Z & X so vehicle doesn't tilt/wobble in GTA SA
    avg_front_z = (wheel_pivots["wheel_lf_dummy"][2] + wheel_pivots["wheel_rf_dummy"][2]) * 0.5
    avg_rear_z = (wheel_pivots["wheel_lb_dummy"][2] + wheel_pivots["wheel_rb_dummy"][2]) * 0.5
    front_x = max(abs(wheel_pivots["wheel_lf_dummy"][0]), abs(wheel_pivots["wheel_rf_dummy"][0]))
    rear_x = max(abs(wheel_pivots["wheel_lb_dummy"][0]), abs(wheel_pivots["wheel_rb_dummy"][0]))
    front_y = (wheel_pivots["wheel_lf_dummy"][1] + wheel_pivots["wheel_rf_dummy"][1]) * 0.5
    rear_y = (wheel_pivots["wheel_lb_dummy"][1] + wheel_pivots["wheel_rb_dummy"][1]) * 0.5

    wheel_pivots = {
        "wheel_lf_dummy": (-front_x, front_y, avg_front_z),
        "wheel_rf_dummy": (front_x, front_y, avg_front_z),
        "wheel_lb_dummy": (-rear_x, rear_y, avg_rear_z),
        "wheel_rb_dummy": (rear_x, rear_y, avg_rear_z),
    }

    parts: Dict[str, Dict] = {}
    parts["chassis"] = _extract_part_mesh(obj, buckets["chassis"], (0.0, 0.0, 0.0), material_index=0)

    # Primary wheel geometry goes on wheel_rf_dummy (standard GTA SA wheel clone source)
    if len(buckets["wheel_rf_dummy"]) >= 12:
        wheel_mesh = _extract_part_mesh(obj, buckets["wheel_rf_dummy"], wheel_pivots["wheel_rf_dummy"], material_index=1)
    else:
        wheel_mesh = _build_fallback_wheel_mesh(mat_idx=1)
    wheel_mesh["pivot"] = list(wheel_pivots["wheel_rf_dummy"])
    parts["wheel_rf_dummy"] = wheel_mesh

    # Hinge pivots for damageable ok/dam parts
    part_pivots = {
        "bonnet": template_pivots.get("bonnet_dummy", (0.0, max_y * 0.35, 0.38)),
        "boot": template_pivots.get("boot_dummy", (0.0, min_y * 0.38, 0.42)),
        "door_lf": template_pivots.get("door_lf_dummy", (-default_track, max_y * 0.25, 0.05)),
        "door_rf": template_pivots.get("door_rf_dummy", (default_track, max_y * 0.25, 0.05)),
        "bumper_f": template_pivots.get("bumper_f_dummy", (0.0, max_y * 0.88, -0.18)),
        "bumper_r": template_pivots.get("bumper_r_dummy", (0.0, min_y * 0.88, -0.16)),
    }

    for base_name, pivot in part_pivots.items():
        ok_key = f"{base_name}_ok"
        dam_key = f"{base_name}_dam"
        faces = buckets.get(ok_key, [])
        if faces:
            parts[ok_key] = _extract_part_mesh(obj, faces, pivot, material_index=0, dent_damage=False)
            parts[dam_key] = _extract_part_mesh(obj, faces, pivot, material_index=0, dent_damage=True)

    payload = {
        "materials": [
            {"name": "vehicle_body", "texture_name": tex_name, "color": [255, 255, 255, 255]},
            {"name": "vehicle_wheels", "texture_name": tex_name, "color": [230, 230, 235, 255]},
        ],
        "wheel_pivots": {k: list(v) for k, v in wheel_pivots.items()},
        "part_pivots": {f"{k}_dummy": list(v) for k, v in part_pivots.items()},
        "parts": parts,
    }

    out_json = output_dir / "parts_export.json"
    out_json.write_text(json.dumps(payload), encoding="utf-8")
    return out_json


def main() -> None:
    argv = sys.argv[sys.argv.index("--") + 1 :] if "--" in sys.argv else sys.argv[1:]
    parser = argparse.ArgumentParser(description="Headless Blender GTA SA Car Processor")
    parser.add_argument("--input", required=True)
    parser.add_argument("--output-dir", required=True)
    parser.add_argument("--preset", default="sedan")
    parser.add_argument("--target-tris", type=int, default=8500)
    parser.add_argument("--template-json", required=False)
    args = parser.parse_args(argv)

    out_dir = Path(args.output_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    template_pivots: Dict[str, Tuple[float, float, float]] = {}
    if args.template_json and Path(args.template_json).exists():
        raw_tpl = json.loads(Path(args.template_json).read_text(encoding="utf-8"))
        for k, v in raw_tpl.items():
            template_pivots[k] = (float(v[0]), float(v[1]), float(v[2]))

    clear_scene()
    obj = import_mesh(Path(args.input))
    clean_and_orient_for_gtasa(obj, args.preset)
    # Keep pre-split budget <= 6800 so ok+dam variants + fallback wheels remain strictly under 12k total tris
    decimate_under_budget(obj, min(args.target_tris, 6800))
    tex_name = unwrap_and_bake_texture(obj, out_dir)
    split_and_export_json(obj, out_dir, tex_name, template_pivots)


if __name__ == "__main__":
    main()

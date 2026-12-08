#!/usr/bin/env python3
"""Generate the three compact GLB assets consumed by Jarvis3DScene.

The models are intentionally low-poly and generated during CI so the binary
assets are reproducible and remain small in the repository. Output is written
to app/src/main/assets/models, the Android module's default assets directory.
"""
import math
from pathlib import Path

import numpy as np
import trimesh

OUT = Path("app/src/main/assets/models")
OUT.mkdir(parents=True, exist_ok=True)
CYAN = (45, 220, 245, 255)
DEEP = (8, 28, 42, 255)
MID = (25, 70, 88, 255)
SILVER = (105, 145, 160, 255)
GOLD = (255, 190, 70, 255)
WHITE = (185, 245, 255, 255)

def paint(mesh, color):
    mesh.visual = trimesh.visual.ColorVisuals(
        mesh=mesh,
        vertex_colors=np.tile(np.array(color, dtype=np.uint8), (len(mesh.vertices), 1))
    )
    return mesh

def sphere(radius, pos, color, subdivisions=2):
    mesh = trimesh.creation.icosphere(subdivisions=subdivisions, radius=radius)
    mesh.apply_translation(pos)
    return paint(mesh, color)

def box(extents, pos, color):
    mesh = trimesh.creation.box(extents=extents)
    mesh.apply_translation(pos)
    return paint(mesh, color)

def cylinder(radius, height, pos, color, sections=24):
    mesh = trimesh.creation.cylinder(radius=radius, height=height, sections=sections)
    mesh.apply_translation(pos)
    return paint(mesh, color)

def torus(major, minor, pos, color, major_sections=32, minor_sections=6):
    vertices, faces = [], []
    for i in range(major_sections):
        a = 2 * math.pi * i / major_sections
        for j in range(minor_sections):
            b = 2 * math.pi * j / minor_sections
            vertices.append([
                pos[0] + (major + minor * math.cos(b)) * math.cos(a),
                pos[1] + (major + minor * math.cos(b)) * math.sin(a),
                pos[2] + minor * math.sin(b)
            ])
    for i in range(major_sections):
        for j in range(minor_sections):
            a = i * minor_sections + j
            b = ((i + 1) % major_sections) * minor_sections + j
            c = ((i + 1) % major_sections) * minor_sections + (j + 1) % minor_sections
            d = i * minor_sections + (j + 1) % minor_sections
            faces.extend([[a, b, c], [a, c, d]])
    return paint(trimesh.Trimesh(vertices=vertices, faces=faces, process=False), color)

def orient_z_up_to_y_up(meshes):
    """Trimesh primitives are Z-up; glTF/SceneView scenes are Y-up."""
    transform = np.array([
        [1.0, 0.0, 0.0, 0.0],
        [0.0, 0.0, 1.0, 0.0],
        [0.0, -1.0, 0.0, 0.0],
        [0.0, 0.0, 0.0, 1.0],
    ], dtype=np.float64)
    for mesh in meshes:
        mesh.apply_transform(transform)
    return meshes

def export(name, meshes):
    groups = {}
    for mesh in meshes:
        color = tuple(int(v) for v in mesh.visual.vertex_colors[0])
        groups.setdefault(color, []).append(mesh)
    scene = trimesh.Scene()
    for index, (color, group) in enumerate(groups.items()):
        scene.add_geometry(trimesh.util.concatenate(group), geom_name=f"material_{index}")
    output = OUT / f"{name}.glb"
    scene.export(output)
    payload = output.read_bytes()
    if len(payload) < 20 or payload[:4] != b"glTF":
        raise RuntimeError(f"Generator produced an invalid GLB: {output}")
    version = int.from_bytes(payload[4:8], "little")
    declared_length = int.from_bytes(payload[8:12], "little")
    if version != 2 or declared_length != len(payload):
        raise RuntimeError(f"Generator produced an invalid GLB header: {output}")
    print(f"{output}: {len(payload)} bytes")

# Core: luminous central sphere and three orbital rings.
meshes = [
    sphere(.92, (0, 0, 0), DEEP, 2),
    sphere(.75, (0, 0, 0), MID, 1),
    sphere(.24, (0, 0, 0), WHITE, 1),
    sphere(.13, (0, 0, 0), CYAN, 1),
    torus(1.05, .022, (0, 0, 0), CYAN),
    torus(.96, .014, (0, 0, .12), CYAN),
]
for z in (-.62, -.3, 0, .3, .62):
    meshes.append(torus(max(.3, 1 - z*z) ** .5 * .91, .006, (0, 0, z), CYAN, 24, 4))
export("jarvis_core", meshes)

# Holographic android, facing the viewer (-Y).
meshes = [
    sphere(.22, (0, 0, 2.18), SILVER, 2),
    sphere(.18, (0, -.17, 2.18), DEEP, 2),
    sphere(.07, (0, -.30, 2.18), CYAN, 1),
    box((.16, .16, .18), (0, 0, 1.92), MID),
    box((.66, .32, .58), (0, 0, 1.55), SILVER),
    box((.52, .25, .42), (0, -.03, 1.5), DEEP),
    sphere(.14, (0, -.18, 1.57), CYAN, 2),
    box((.28, .30, .34), (0, 0, 1.12), MID),
]
for side in (-1, 1):
    x = side
    meshes += [
        sphere(.16, (x*.39, 0, 1.78), SILVER, 1),
        box((.18, .2, .52), (x*.49, 0, 1.48), MID),
        sphere(.11, (x*.5, -.02, 1.18), CYAN, 1),
        box((.16, .18, .46), (x*.53, 0, .94), SILVER),
        sphere(.12, (x*.53, -.03, .68), DEEP, 1),
        box((.25, .28, .62), (x*.17, 0, .62), MID),
        box((.23, .3, .56), (x*.17, 0, .24), SILVER),
        box((.32, .42, .12), (x*.17, -.05, -.08), DEEP),
    ]
meshes += [torus(.72, .018, (0, 0, -.15), CYAN, 48, 6), torus(.48, .012, (0, 0, -.13), CYAN, 48, 6)]
export("jarvis_hologram_android", orient_z_up_to_y_up(meshes))

# Cylindrical archive room with day/night shelf markers.
meshes = [
    cylinder(2.5, .12, (0, 0, 0), MID, 32),
    cylinder(2.5, .10, (0, 0, 2.7), MID, 32),
    cylinder(2.62, 2.55, (0, 0, 1.35), DEEP, 32),
    torus(2.48, .028, (0, 0, .12), CYAN),
    torus(2.48, .028, (0, 0, 2.62), CYAN),
]
for z in (.65, 1.35, 2.05):
    meshes.append(torus(2.15, .04, (0, 0, z), SILVER, 32, 5))
    for index in range(8):
        angle = 2 * math.pi * index / 8
        x, y = 2.12 * math.cos(angle), 2.12 * math.sin(angle)
        meshes.append(box((.42, .09, .3), (x, y, z + .17), GOLD if z < 1 else CYAN))
meshes += [
    cylinder(.65, .16, (0, 0, .18), SILVER, 24),
    torus(.6, .02, (0, 0, .28), CYAN),
    cylinder(.28, .35, (0, 0, .43), MID, 16),
    sphere(.16, (0, 0, .7), WHITE, 1),
]
export("jarvis_archive_chamber", orient_z_up_to_y_up(meshes))

#!/usr/bin/env python3
"""Generate compact, reproducible GLB assets for Jarvis.

Trimesh primitives are authored Z-up. glTF and SceneView use Y-up, so all
character/chamber meshes are converted before export and checked by bounds.
"""
import copy
import math
from pathlib import Path

import numpy as np
import trimesh

OUT = Path("app/src/main/assets/models")
OUT.mkdir(parents=True, exist_ok=True)

CYAN = (45, 220, 245, 255)
DEEP = (5, 18, 30, 255)
MID = (22, 57, 76, 255)
SILVER = (105, 145, 160, 255)
LIGHT = (155, 205, 215, 255)
GOLD = (255, 190, 70, 255)
WHITE = (205, 248, 255, 255)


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


def ellipsoid(radii, pos, color, subdivisions=3):
    mesh = trimesh.creation.icosphere(subdivisions=subdivisions, radius=1.0)
    mesh.apply_scale(radii)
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


def torus(major, minor, pos, color, major_sections=40, minor_sections=8):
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


def rotate_mesh(mesh, angle, axis):
    mesh.apply_transform(trimesh.transformations.rotation_matrix(angle, axis))
    return mesh


def orient_z_up_to_y_up(meshes):
    """Convert Z-up Trimesh geometry to the Y-up glTF/SceneView convention."""
    transform = np.array([
        [1.0, 0.0, 0.0, 0.0],
        [0.0, 0.0, 1.0, 0.0],
        [0.0, -1.0, 0.0, 0.0],
        [0.0, 0.0, 0.0, 1.0],
    ], dtype=np.float64)
    for mesh in meshes:
        mesh.apply_transform(transform)
    bounds = np.vstack([mesh.bounds for mesh in meshes])
    center = (bounds.min(axis=0) + bounds.max(axis=0)) / 2.0
    center_transform = np.eye(4, dtype=np.float64)
    center_transform[:3, 3] = -center
    for mesh in meshes:
        mesh.apply_transform(center_transform)
    return meshes


def validate_y_up(name, meshes, minimum_height):
    bounds = np.vstack([mesh.bounds for mesh in meshes])
    y_height = float(bounds[:, 1].max() - bounds[:, 1].min())
    if y_height < minimum_height:
        raise RuntimeError("{} is not Y-up: vertical extent {:.3f}".format(name, y_height))
    print("{} Y-up vertical extent: {:.3f}".format(name, y_height))


def export(name, meshes):
    groups = {}
    for mesh in meshes:
        color = tuple(int(v) for v in mesh.visual.vertex_colors[0])
        groups.setdefault(color, []).append(mesh)
    scene = trimesh.Scene()
    for index, (color, group) in enumerate(groups.items()):
        scene.add_geometry(trimesh.util.concatenate(group), geom_name="material_{}".format(index))
    output = OUT / "{}.glb".format(name)
    scene.export(output)
    payload = output.read_bytes()
    if len(payload) < 20 or payload[:4] != b"glTF":
        raise RuntimeError("Generator produced an invalid GLB: {}".format(output))
    version = int.from_bytes(payload[4:8], "little")
    declared_length = int.from_bytes(payload[8:12], "little")
    if version != 2 or declared_length != len(payload):
        raise RuntimeError("Generator produced an invalid GLB header: {}".format(output))
    print("{}: {} bytes".format(output, len(payload)))


def make_android_meshes():
    """Stylised full-body android with a readable head, torso and segmented limbs."""
    meshes = [
        # Head shell and faceplate (front is -Y before the Y-up conversion).
        ellipsoid((.19, .16, .24), (0, 0, 2.18), LIGHT),
        ellipsoid((.145, .055, .15), (0, -.145, 2.17), DEEP),
        ellipsoid((.045, .025, .025), (-.065, -.192, 2.19), CYAN, 2),
        ellipsoid((.045, .025, .025), (.065, -.192, 2.19), CYAN, 2),
        ellipsoid((.075, .035, .055), (0, -.19, 2.08), SILVER, 2),
        ellipsoid((.075, .075, .08), (0, 0, 2.39), CYAN, 2),
        cylinder(.085, .15, (0, 0, 1.94), MID, 16),

        # Torso armour and chest reactor.
        ellipsoid((.31, .19, .39), (0, 0, 1.56), MID),
        ellipsoid((.275, .145, .27), (0, -.075, 1.63), LIGHT),
        ellipsoid((.09, .035, .09), (0, -.205, 1.68), WHITE, 2),
        torus(.115, .012, (0, -.205, 1.68), CYAN, 32, 6),
        ellipsoid((.23, .16, .16), (0, 0, 1.22), DEEP),
        box((.12, .035, .2), (0, -.17, 1.51), SILVER),

        # Shoulder caps, upper/lower arms and hands.
        ellipsoid((.17, .18, .18), (-.36, 0, 1.79), LIGHT),
        ellipsoid((.17, .18, .18), (.36, 0, 1.79), LIGHT),
        ellipsoid((.12, .14, .30), (-.46, 0, 1.49), MID),
        ellipsoid((.12, .14, .30), (.46, 0, 1.49), MID),
        ellipsoid((.105, .13, .12), (-.48, 0, 1.18), CYAN),
        ellipsoid((.105, .13, .12), (.48, 0, 1.18), CYAN),
        ellipsoid((.105, .12, .29), (-.50, -.015, .91), LIGHT),
        ellipsoid((.105, .12, .29), (.50, -.015, .91), LIGHT),
        ellipsoid((.09, .09, .13), (-.50, -.02, .63), MID),
        ellipsoid((.09, .09, .13), (.50, -.02, .63), MID),

        # Pelvis, articulated thighs, knees, shins and feet.
        ellipsoid((.25, .17, .19), (0, 0, 1.16), SILVER),
        ellipsoid((.145, .16, .34), (-.155, 0, .83), MID),
        ellipsoid((.145, .16, .34), (.155, 0, .83), MID),
        ellipsoid((.12, .14, .13), (-.155, 0, .50), CYAN),
        ellipsoid((.12, .14, .13), (.155, 0, .50), CYAN),
        ellipsoid((.12, .14, .34), (-.155, 0, .22), LIGHT),
        ellipsoid((.12, .14, .34), (.155, 0, .22), LIGHT),
        ellipsoid((.14, .22, .09), (-.155, -.055, -.02), SILVER),
        ellipsoid((.14, .22, .09), (.155, -.055, -.02), SILVER),

        # Fine luminous seams and the holographic floor ring.
        box((.012, .012, .38), (-.19, -.19, 1.57), CYAN),
        box((.012, .012, .38), (.19, -.19, 1.57), CYAN),
        torus(.72, .014, (0, 0, -.14), CYAN, 48, 6),
        torus(.54, .009, (0, 0, -.13), CYAN, 48, 6),
    ]
    return meshes


# CORE — bright glass sphere with three orbital planes.
core = [
    sphere(.92, (0, 0, 0), DEEP, 3),
    sphere(.75, (0, 0, 0), MID, 2),
    sphere(.26, (0, 0, 0), WHITE, 2),
    sphere(.14, (0, 0, 0), CYAN, 2),
    torus(1.05, .022, (0, 0, 0), CYAN),
    rotate_mesh(torus(.98, .015, (0, 0, 0), CYAN), math.pi / 2, (1, 0, 0)),
    rotate_mesh(torus(.91, .012, (0, 0, 0), CYAN), math.pi / 2, (0, 1, 0)),
]
for z in (-.62, -.3, 0, .3, .62):
    core.append(torus(max(.3, 1 - z * z) ** .5 * .91, .006, (0, 0, z), CYAN, 28, 4))
export("jarvis_core", core)


# ANDROID — convert to glTF Y-up before exporting.
android_meshes = make_android_meshes()
android_y_up = orient_z_up_to_y_up(copy.deepcopy(android_meshes))
validate_y_up("jarvis_hologram_android", android_y_up, 2.4)
export("jarvis_hologram_android", android_y_up)


# ARCHIVE — a futuristic cabinet room with paired day/night storage chests.
# Geometry is authored Z-up and converted to glTF Y-up below.
archive = [
    # Back wall, side columns, roof and floor frame.
    box((3.0, .16, 2.9), (0, .82, 1.42), DEEP),
    box((.16, .72, 2.9), (-1.42, .38, 1.42), MID),
    box((.16, .72, 2.9), (1.42, .38, 1.42), MID),
    box((3.0, .72, .12), (0, .38, .08), MID),
    box((3.0, .72, .12), (0, .38, 2.78), MID),
    # Luminous vertical rails and floor platform.
    box((.025, .04, 2.55), (-1.30, .27, 1.42), CYAN),
    box((.025, .04, 2.55), (1.30, .27, 1.42), CYAN),
    box((2.72, .06, .035), (0, .22, .18), CYAN),
    box((2.72, .06, .035), (0, .22, 2.66), CYAN),
]
# Three illuminated shelves, each with a gold day cabinet and cyan night cabinet.
for height in (.58, 1.35, 2.12):
    archive.append(box((2.62, .62, .075), (0, .02, height), SILVER))
    archive.append(box((2.62, .035, .035), (0, -.30, height + .055), CYAN))
    for side, color in ((-.68, GOLD), (.68, CYAN)):
        # Cabinet body and front door panel.
        archive.append(box((.88, .48, .43), (side, -.12, height + .30), MID))
        archive.append(box((.78, .045, .34), (side, -.37, height + .30), color))
        archive.append(box((.22, .035, .055), (side, -.405, height + .50), color))
        archive.append(box((.16, .045, .035), (side, -.41, height + .14), SILVER))
        archive.append(box((.09, .035, .035), (side, -.43, height + .30), WHITE))
# Header and base accents.
archive.extend([
    box((1.45, .05, .09), (0, -.02, 2.82), CYAN),
    box((1.45, .05, .09), (0, -.02, .04), GOLD),
])
archive_y_up = orient_z_up_to_y_up(archive)
validate_y_up("jarvis_archive_chamber", archive_y_up, 2.5)
export("jarvis_archive_chamber", archive_y_up)


# HUD MODULES: volumetric housings with real chassis depth, inset faces and raised rails.
hud = []
for x, z, width, height, accent in (
    (-1.12, 1.05, 1.05, .72, CYAN),
    (-1.12, -.05, 1.05, .72, GOLD),
    (1.12, 1.05, 1.05, .72, CYAN),
    (1.12, -.05, 1.05, .72, CYAN),
):
    hud.append(box((width, .16, height), (x, .02, z), DEEP))
    hud.append(box((width - .10, .055, height - .10), (x, -.092, z), MID))
    hud.append(box((width - .18, .018, height - .18), (x, -.128, z), DEEP))
    hud.append(box((width - .08, .045, .035), (x, -.115, z + height / 2 - .025), accent))
    hud.append(box((width - .08, .045, .035), (x, -.115, z - height / 2 + .025), accent))
    hud.append(box((.035, .045, height - .08), (x - width / 2 + .025, -.115, z), accent))
    hud.append(box((.035, .045, height - .08), (x + width / 2 - .025, -.115, z), accent))
    hud.append(box((.24, .035, .025), (x, -.15, z + height / 2 - .10), WHITE))
hud.extend([
    box((.52, .22, .16), (0, .02, -.68), MID),
    box((.42, .08, .07), (0, -.13, -.68), CYAN),
    torus(.42, .018, (0, 0, -.68), CYAN, 40, 8),
])
hud_y_up = orient_z_up_to_y_up(hud)
validate_y_up("jarvis_hud_modules", hud_y_up, 1.5)
export("jarvis_hud_modules", hud_y_up)

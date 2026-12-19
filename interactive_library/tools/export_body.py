"""Takes the parts of one body model out of Z-Anatomy / BodyParts3D and writes <model>.glb.
run: python export_body.py Startup.blend bp3d_folder out_folder [model ...]   (needs the bpy package)
Never add Z-Anatomy's kidney, inner ear or 'White matter': their licences do not allow commercial use or are unclear."""
import sys, re, json, os
import bpy
from mathutils import Matrix
from body_parts import MODELS
BAN = re.compile(r'^(Kidney|Renal pelvis|White matter|Cochlea|Vestibule|Semicircular|Labyrinth)')
source, bp, out, *only = sys.argv[sys.argv.index('--') + 1:] if '--' in sys.argv else sys.argv[1:]
bpy.ops.wm.open_mainfile(filepath=source)
graph = bpy.context.evaluated_depsgraph_get()
main = bpy.context.window.scene
names = [o.name for o in bpy.data.objects if o.type in ('MESH', 'CURVE') and not re.search(r'\.(j|i|g|s|t|e\d*[lr]?|o\d*[lr]?|or|er|ol|el|\d+)$', o.name)]
for model, spec in MODELS.items():
    if only and model not in only: continue
    bpy.context.window.scene = main
    groups = {}
    for part, rules in spec['parts'].items():
        for rule in rules:
            if rule.startswith('bp:'):
                for f in rule[3:].split(','):
                    before = set(bpy.data.objects)
                    bpy.ops.wm.obj_import(filepath=f'{bp}/{f}.obj', forward_axis='Y', up_axis='Z')
                    for o in set(bpy.data.objects) - before:
                        me = o.data.copy(); me.transform(Matrix.Translation(spec.get('shift', (0, 0, 0))) @ Matrix.Scale(.001, 4) @ o.matrix_world); groups.setdefault(part, []).append(me)
                        bpy.data.objects.remove(o)
                continue
            if rule in ('ring', 'shell'):  # two simple shapes we add, because the source has no usable piece for them
                if rule == 'ring':
                    bpy.ops.mesh.primitive_torus_add(major_radius=.0082, minor_radius=.0017, major_segments=64, minor_segments=14, location=(-.03105, -.0697, 1.5912), rotation=(1.5708, 0, 0)); o = bpy.context.object
                    bpy.context.view_layer.update(); me = o.data.copy(); me.transform(o.matrix_world); bpy.data.objects.remove(o)
                else:
                    o = bpy.data.objects['Retina.r']; me = bpy.data.meshes.new_from_object(o.evaluated_get(graph), depsgraph=graph); c = Matrix.Translation((-.03055, -.0615, 1.5907)); me.transform(c @ Matrix.Scale(1.035, 4) @ c.inverted() @ o.matrix_world)
                groups.setdefault(part, []).append(me); continue
            found = [n for n in names if re.fullmatch(rule + r'(\.[lr])?', n)]
            if spec.get('side'): found = [n for n in found if not re.search(r'\.[lr]$', n) or n.endswith(spec['side'])]
            if not found: print('MISSING', model, part, rule)
            for n in found:
                assert not BAN.match(n), n
                o = bpy.data.objects[n]
                if o.type == 'CURVE': o.data.resolution_u = min(o.data.resolution_u, 6)
                try: me = bpy.data.meshes.new_from_object(o.evaluated_get(graph), depsgraph=graph)
                except RuntimeError as e: print('SKIP', n, e); continue
                if not len(me.polygons): print('EMPTY', n); continue
                me.transform(o.matrix_world)
                if n == 'Hypothalamus':  # one stray point hangs 45 cm below it
                    import bmesh
                    b = bmesh.new(); b.from_mesh(me); bmesh.ops.delete(b, geom=[v for v in b.verts if v.co.z < 1.6], context='VERTS'); b.to_mesh(me); b.free()
                groups.setdefault(part, []).append(me)
    lo, hi = [1e9] * 3, [-1e9] * 3
    for ms in groups.values():
        for me in ms:
            for v in me.vertices:
                for i in range(3): lo[i] = min(lo[i], v.co[i]); hi[i] = max(hi[i], v.co[i])
    size = max(h - l for h, l in zip(hi, lo)); mid = [(h + l) / 2 for h, l in zip(hi, lo)]
    fit = Matrix.Scale(2.2 / size, 4) @ Matrix.Translation([-m for m in mid])
    scene = bpy.data.scenes.new(model); bpy.context.window.scene = scene
    total = sum(len(m.polygons) for ms in groups.values() for m in ms); share = min(1, spec.get('faces', 60000) / total)
    for part, ms in groups.items():
        objs = []
        for me in ms:
            me.transform(fit); me.materials.clear()
            o = bpy.data.objects.new(part, me); scene.collection.objects.link(o); objs.append(o)
        with bpy.context.temp_override(active_object=objs[0], selected_editable_objects=objs, object=objs[0], scene=scene):
            if len(objs) > 1: bpy.ops.object.join()
        o = objs[0]; o.name = part
        if o.data.shape_keys: o.shape_key_clear()
        n = len(o.data.polygons); keep = min(1, max(share, 900 / n))
        if keep < .95:
            t = o.modifiers.new('thin', 'DECIMATE'); t.ratio = keep
            with bpy.context.temp_override(active_object=o, object=o, scene=scene): bpy.ops.object.modifier_apply(modifier='thin')
        for p in o.data.polygons: p.use_smooth = True
        print(model, part, n, '->', len(o.data.polygons), [round(v, 2) for v in o.dimensions])
    bpy.ops.export_scene.gltf(filepath=f'{out}/{model}.glb', export_format='GLB', use_active_scene=True, export_materials='NONE', export_texcoords=False, export_normals=True, export_animations=False, export_yup=True)
    for o in list(scene.objects): bpy.data.objects.remove(o)  # or the next model's parts get '.001' names
    print('WROTE', model, os.path.getsize(f'{out}/{model}.glb') // 1024, 'KB')

"""Takes only the heart out of the Z-Anatomy template (CC BY-SA 4.0) and writes assets/heart.glb.
run: python export_heart.py Startup.blend heart.glb   (needs the bpy package)"""
import sys
import bpy
from mathutils import Matrix

PARTS = {
    # Z-Anatomy name -> name used by the viewer (several pieces may share one)
    'Right atrium': 'right_atrium', 'Left atrium': 'left_atrium',
    'Right ventricle': 'right_ventricle', 'Left ventricle': 'left_ventricle',
    'Inferior leaflet of right atrioventricular valve': 'tricuspid_valve',
    'Septal leaflet of right atrioventricular valve': 'tricuspid_valve',
    'Posterior leaflet of left atrioventricular valve': 'mitral_valve',
    'Right semilunar leaflet of pulmonary valve': 'pulmonary_valve',
    'Anterior semilunar leaflet of pulmonary valve': 'pulmonary_valve',
    'Left semilunar leaflet of pulmonary valve': 'pulmonary_valve',
    'Right coronary leaflet': 'aortic_valve', 'Left coronary leaflet': 'aortic_valve',
    'Non-coronary leaflet': 'aortic_valve',
    'Inferior papillary muscle of left ventricle': 'papillary_muscles',
    'Anterior papillary muscle of right ventricle': 'papillary_muscles',
    'Inferior papillary muscle of right ventricle': 'papillary_muscles',
    'Septal papillary muscle of right ventricle': 'papillary_muscles',
    'Ascending aorta': 'aorta', 'Aortic arch': 'aorta', 'Brachiocephalic trunk': 'aorta',
    'Pulmonary trunk': 'pulmonary_artery', 'Bifurcation of pulmonary trunk': 'pulmonary_artery',
    'Right pulmonary artery': 'pulmonary_artery', 'Left pulmonary artery': 'pulmonary_artery',
    'Left inferior pulmonary vein': 'pulmonary_veins', 'Left superior pulmonary vein': 'pulmonary_veins',
    'Right inferior pulmonary vein': 'pulmonary_veins', 'Right superior pulmonary vein': 'pulmonary_veins',
    'Superior vena cava': 'superior_vena_cava',
    'Inferior vena cava (thoracic part)': 'inferior_vena_cava',
    'Left coronary artery': 'coronary_arteries', 'Right coronary artery': 'coronary_arteries',
    'Anterior interventricular artery': 'coronary_arteries', 'Circumflex artery of heart': 'coronary_arteries',
    'Right inferolateral branch of right coronary artery': 'coronary_arteries',
    'Great cardiac vein': 'cardiac_veins', 'Middle cardiac vein': 'cardiac_veins',
    'Coronary sinus': 'cardiac_veins', 'Inferior vein of left ventricle': 'cardiac_veins',
}
KEEP_SHARE = {'coronary_arteries': .2, 'cardiac_veins': .2, 'tricuspid_valve': .2, 'mitral_valve': .35,
              'pulmonary_valve': .35, 'papillary_muscles': .5, 'right_atrium': .8, 'right_ventricle': .8,
              'left_ventricle': .8}
CENTRE = Matrix.Translation((-0.022, 0.025, -1.295))

source, target = sys.argv[-2:]
bpy.ops.wm.open_mainfile(filepath=source)
graph = bpy.context.evaluated_depsgraph_get()
groups, missing = {}, []
for name, part in PARTS.items():
    obj = bpy.data.objects.get(name)
    if obj is None:
        missing.append(name)
        continue
    if obj.type == 'CURVE':
        obj.data.resolution_u = min(obj.data.resolution_u, 6)
    mesh = bpy.data.meshes.new_from_object(obj.evaluated_get(graph), depsgraph=graph)
    mesh.transform(Matrix.Scale(10, 4) @ CENTRE @ obj.matrix_world)
    groups.setdefault(part, []).append(mesh)
print('missing', missing)

scene = bpy.data.scenes.new('heart')
bpy.context.window.scene = scene
for part, meshes in groups.items():
    objects = []
    for mesh in meshes:
        mesh.materials.clear()
        o = bpy.data.objects.new(part, mesh)
        scene.collection.objects.link(o)
        objects.append(o)
    with bpy.context.temp_override(active_object=objects[0], selected_editable_objects=objects, object=objects[0], scene=scene):
        if len(objects) > 1:
            bpy.ops.object.join()
    objects[0].name = part
    if part in KEEP_SHARE:          # tubes and leaflets are far finer than a phone needs
        thin = objects[0].modifiers.new('thin', 'DECIMATE')
        thin.ratio = KEEP_SHARE[part]
        with bpy.context.temp_override(active_object=objects[0], object=objects[0], scene=scene):
            bpy.ops.object.modifier_apply(modifier='thin')
    for p in objects[0].data.polygons:
        p.use_smooth = True
    print(part, len(objects[0].data.polygons), [round(v, 2) for v in objects[0].dimensions])
bpy.ops.export_scene.gltf(filepath=target, export_format='GLB', use_active_scene=True, export_materials='NONE',
                          export_texcoords=False, export_normals=True, export_animations=False, export_yup=True)

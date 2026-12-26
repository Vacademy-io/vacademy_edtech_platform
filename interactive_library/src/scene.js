import { WebGLRenderer, PerspectiveCamera, Scene, HemisphereLight, DirectionalLight, Raycaster, Vector2 } from 'three';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';

/** A stage for 3D things: turns with one finger, zooms with two, draws only when something changed. */
export const makeScene = (stage, { distance = 4, near = 1.2, far = 10, background = 0xf5f6fb, pan = false } = {}) => {
  const renderer = new WebGLRenderer({ antialias: true });
  renderer.setPixelRatio(Math.min(devicePixelRatio || 1, 2));
  renderer.setClearColor(background);
  stage.append(renderer.domElement);
  const scene = new Scene();
  const camera = new PerspectiveCamera(40, 1, 0.01, 100);
  camera.position.set(0, 0, distance);
  const sun = new DirectionalLight(0xffffff, 2);
  sun.position.set(1.5, 2, 3);
  camera.add(sun, new HemisphereLight(0xffffff, 0xb8bedb, 1.7));
  scene.add(camera);
  const controls = new OrbitControls(camera, renderer.domElement);
  Object.assign(controls, { enablePan: pan, minDistance: near, maxDistance: far, enableDamping: true, dampingFactor: 0.12 });

  const steps = new Set();
  let dirty = true;
  const draw = () => { dirty = true; };
  controls.addEventListener('change', draw);
  const size = () => {
    const { clientWidth: w, clientHeight: h } = stage;
    if (!w || !h) return;
    renderer.setSize(w, h, false);
    camera.aspect = w / h;
    // Keep the whole thing in view on a tall phone screen.
    camera.fov = w < h ? Math.min(75, (2 * Math.atan(Math.tan(Math.PI / 9) * (h / w)) * 180) / Math.PI) : 40;
    camera.updateProjectionMatrix();
    draw();
  };
  new ResizeObserver(size).observe(stage);
  size();
  const loop = (time) => {
    requestAnimationFrame(loop);
    if (document.hidden) return;
    for (const step of steps) if (step(time) !== false) dirty = true;
    controls.update();
    if (!dirty) return;
    dirty = false;
    renderer.render(scene, camera);
    stage.dispatchEvent(new Event('drawn'));
  };
  requestAnimationFrame(loop);

  const ray = new Raycaster(), point = new Vector2();
  const hit = (event, objects, allow = () => true) => {
    const box = renderer.domElement.getBoundingClientRect();
    point.set(((event.clientX - box.left) / box.width) * 2 - 1, -((event.clientY - box.top) / box.height) * 2 + 1);
    ray.setFromCamera(point, camera);
    return ray.intersectObjects(objects, false).find(allow) ?? null;
  };
  /** A tap, not the end of a drag. */
  const onTap = (act) => {
    let down = null;
    renderer.domElement.addEventListener('pointerdown', (e) => { down = [e.clientX, e.clientY]; });
    renderer.domElement.addEventListener('pointerup', (e) => {
      if (down && Math.hypot(e.clientX - down[0], e.clientY - down[1]) < 8) act(e);
      down = null;
    });
  };
  return { scene, camera, controls, renderer, steps, draw, hit, onTap };
};

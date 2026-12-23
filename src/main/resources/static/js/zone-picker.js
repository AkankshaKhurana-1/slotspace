/* The zone picker: a 2D floor plan, a 3D view and a table, all driven by one
   selection. The 3D view is built from the same zone records as the plan, so
   the two can never disagree. */
import * as THREE from '/vendor/three/three.module.js';
import { OrbitControls } from '/vendor/three/addons/controls/OrbitControls.js';
import { Disposables, supportsWebGL, makeRenderer, addLighting, onResize }
  from '/js/three/warehouse-scene.js';

const STATE_COLOUR = {
  AVAILABLE:   0x22C08A,
  HELD:        0xE05260,
  PENDING:     0xF0A62E,
  UNAVAILABLE: 0x5A6B85,
  INACTIVE:    0x44536B
};

const mount = document.getElementById('zone3d');
const zones = readZones();
let selectedId = null;

/* ------------------------------------------------------------------ view switch */
// The owner's editor shows the same scene under its own buttons, so the
// starter is exposed rather than tied to one page's markup.
window.slotspace = window.slotspace || {};
window.slotspace.startZone3D = function () { startThree(); };

const panels = document.querySelectorAll('[data-panel]');
document.querySelectorAll('[data-zoneview]').forEach(btn => {
  btn.addEventListener('click', () => {
    const want = btn.dataset.zoneview;
    document.querySelectorAll('[data-zoneview]').forEach(b => b.classList.toggle('is-on', b === btn));
    panels.forEach(p => { p.hidden = p.dataset.panel !== want; });
    if (want === 'three') startThree();
  });
});

/* ------------------------------------------------------------------ selection */
function select(id) {
  selectedId = id;
  const z = zones.find(z => String(z.id) === String(id));
  document.querySelectorAll('.plan-zone').forEach(g =>
    g.classList.toggle('is-selected', g.dataset.zone === String(id)));
  document.querySelectorAll('[data-zone-row]').forEach(tr =>
    tr.classList.toggle('is-selected', tr.dataset.zoneRow === String(id)));
  if (meshes) {
    meshes.forEach(m => { m.userData.selected = String(m.userData.zone.id) === String(id); paint(m); });
  }
  renderDetail(z);
}

document.querySelectorAll('.plan-zone').forEach(g => {
  g.addEventListener('click', () => select(g.dataset.zone));
  g.addEventListener('keydown', e => {
    if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); select(g.dataset.zone); }
  });
});
document.querySelectorAll('[data-zone-row]').forEach(tr => {
  tr.addEventListener('click', () => select(tr.dataset.zoneRow));
});

function renderDetail(z) {
  const empty = document.getElementById('zone-detail-empty');
  const body = document.getElementById('zone-detail-body');
  // The owner's editor shows the same scene without this panel.
  if (!empty || !body) return;
  if (!z) { empty.hidden = false; body.hidden = true; return; }
  empty.hidden = true;
  body.hidden = false;

  const facts = [
    ['Dimensions', z.dimensions],
    ['Usable area', fmt(z.area) + ' sq ft'],
    ['Clear height', z.height ? Number(z.height).toFixed(1) + ' ft' : null],
    ['Pallet capacity', z.pallets || null],
    ['Access', z.access],
    ['Minimum stay', z.minDays + ' days'],
    ['Rate', z.price ? '₹' + Number(z.price).toFixed(2) + ' per sq ft / month' : null],
    ['Whole zone', z.monthly ? '₹' + fmt(z.monthly) + ' a month' : null]
  ].filter(([, v]) => v !== null && v !== undefined && v !== '');

  let html = '<div class="row-between"><h3>' + esc(z.code) + ' · ' + esc(z.name) + '</h3>' +
             '<span class="state is-' + z.state.toLowerCase() + '">' + esc(z.stateLabel) + '</span></div>' +
             '<dl class="zone-facts">' +
             facts.map(([k, v]) => '<div><dt>' + esc(k) + '</dt><dd>' + esc(String(v)) + '</dd></div>').join('') +
             '</dl>';

  if (z.goods && z.goods.length) {
    html += '<p class="muted" style="font-size:var(--step--2)">Accepts: ' +
            z.goods.map(esc).join(', ') + '</p>';
  }

  if (z.reasons && z.reasons.length) {
    html += '<div class="alert alert-warn"><div><strong>Why this zone was not offered</strong><ul>' +
            z.reasons.map(r => '<li>' + esc(r) + '</li>').join('') + '</ul></div></div>';
  } else if (z.state === 'AVAILABLE' && z.estimatedPrice && Number(z.estimatedPrice) > 0) {
    html += '<div class="alert alert-ok"><div>Fits your requirement. Estimated total ₹' +
            fmt(z.estimatedPrice) + ' for the dates given' +
            (z.utilisation ? ', using ' + z.utilisation + '% of the zone' : '') + '.</div></div>';
  }
  body.innerHTML = html;
}

/* ------------------------------------------------------------------ 3D */
let renderer, scene, camera, controls, meshes, disposables, started = false, raf = 0;

function startThree() {
  if (started || !mount) return;
  started = true;

  if (!supportsWebGL()) {
    const note = document.getElementById('zone3d-fallback');
    if (note) note.hidden = false;
    mount.hidden = true;
    return;
  }

  const widthFt = Number(mount.dataset.width) || 100;
  const depthFt = Number(mount.dataset.depth) || 60;

  disposables = new Disposables();
  scene = new THREE.Scene();
  scene.background = new THREE.Color(0x0B1220);

  // Frame the whole floor: distance comes from the plan's diagonal, so a long
  // narrow warehouse and a square one both fit without manual zooming.
  const span = Math.hypot(widthFt, depthFt);
  camera = new THREE.PerspectiveCamera(42, mount.clientWidth / mount.clientHeight, 0.5, span * 12);
  camera.position.set(widthFt / 2 + span * 0.62, span * 0.70, depthFt / 2 + span * 0.92);

  const canvas = document.createElement('canvas');
  mount.appendChild(canvas);
  renderer = makeRenderer(canvas);
  addLighting(scene, disposables);

  // floor
  const floorGeo = new THREE.PlaneGeometry(widthFt, depthFt);
  const floorMat = new THREE.MeshStandardMaterial({ color: 0x16203A, roughness: 0.95 });
  const floor = new THREE.Mesh(floorGeo, floorMat);
  floor.rotation.x = -Math.PI / 2;
  floor.position.set(widthFt / 2, 0, depthFt / 2);
  floor.receiveShadow = true;
  scene.add(floor);
  disposables.track(floorGeo); disposables.track(floorMat);

  const grid = new THREE.GridHelper(Math.max(widthFt, depthFt), 20, 0x2A3A5C, 0x1B2740);
  grid.position.set(widthFt / 2, 0.02, depthFt / 2);
  scene.add(grid);
  disposables.track(grid.geometry); disposables.track(grid.material);

  // one box per zone, at its real footprint and height
  meshes = zones.map(z => {
    const l = Number(z.length) || 10, wd = Number(z.width) || 10;
    const h = Math.max(Number(z.height) || 10, 2) * 0.55;   // scaled so boxes stay readable
    const geo = new THREE.BoxGeometry(l, h, wd);
    const mat = new THREE.MeshStandardMaterial({ roughness: 0.55, metalness: 0.05 });
    const mesh = new THREE.Mesh(geo, mat);
    mesh.position.set(Number(z.x) + l / 2, h / 2, Number(z.y) + wd / 2);
    mesh.castShadow = true;
    mesh.userData = { zone: z, selected: false };
    paint(mesh);
    scene.add(mesh);
    disposables.track(geo); disposables.track(mat);
    return mesh;
  });

  controls = new OrbitControls(camera, renderer.domElement);
  controls.target.set(widthFt / 2, 0, depthFt / 2);
  controls.enableDamping = true;
  controls.maxPolarAngle = Math.PI / 2.15;
  controls.minDistance = span * 0.35;
  controls.maxDistance = span * 2.5;
  controls.update();

  // picking
  const ray = new THREE.Raycaster();
  const pointer = new THREE.Vector2();
  renderer.domElement.addEventListener('pointerdown', e => {
    const r = renderer.domElement.getBoundingClientRect();
    pointer.x = ((e.clientX - r.left) / r.width) * 2 - 1;
    pointer.y = -((e.clientY - r.top) / r.height) * 2 + 1;
    ray.setFromCamera(pointer, camera);
    const hit = ray.intersectObjects(meshes, false)[0];
    if (hit) select(hit.object.userData.zone.id);
  });

  const stopResize = onResize(renderer, camera, mount);

  (function loop() {
    raf = requestAnimationFrame(loop);
    controls.update();
    renderer.render(scene, camera);
  })();

  // Stop drawing when the tab is hidden, and release everything on unload.
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) { cancelAnimationFrame(raf); raf = 0; }
    else if (!raf) { (function loop() { raf = requestAnimationFrame(loop); controls.update(); renderer.render(scene, camera); })(); }
  });
  window.addEventListener('pagehide', () => {
    cancelAnimationFrame(raf);
    stopResize();
    controls.dispose();
    disposables.disposeAll();
    renderer.dispose();
  }, { once: true });

  if (selectedId) select(selectedId);
}

function paint(mesh) {
  const z = mesh.userData.zone;
  const base = STATE_COLOUR[z.state] ?? STATE_COLOUR.UNAVAILABLE;
  mesh.material.color.setHex(base);
  mesh.material.opacity = z.state === 'AVAILABLE' ? 1 : 0.82;
  mesh.material.transparent = z.state !== 'AVAILABLE';
  mesh.material.emissive.setHex(mesh.userData.selected ? 0x2563EB : 0x000000);
  mesh.material.emissiveIntensity = mesh.userData.selected ? 0.55 : 0;
}

/* ------------------------------------------------------------------ helpers */
function readZones() {
  if (!mount) return [];
  try { return JSON.parse(mount.dataset.zones || '[]'); } catch (e) { return []; }
}
function fmt(n) {
  return Number(n).toLocaleString('en-IN', { maximumFractionDigits: 0 });
}
function esc(s) {
  return String(s).replace(/[&<>"']/g, c =>
    ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

/**
 * Shared Three.js warehouse builder.
 *
 * Geometry is generated, not loaded: a shell, a floor with bay markings,
 * racking, pallets and dock doors. Everything is instanced or reused so the
 * scene stays light enough for a phone, and every resource is disposable.
 */
import * as THREE from '/vendor/three/three.module.js';

export const PALETTE = {
  night:      0x070C18,
  floor:      0x121A2B,
  floorLine:  0x2A3D5F,
  shell:      0x16213A,
  steel:      0x33496F,
  rack:       0x23324F,
  available:  0x22D3EE,
  reserved:   0xF59E0B,
  pending:    0x8B5CF6,
  unavailable:0x475569,
  selected:   0x2B6BFF,
  pallet:     0xB08457,
  crate:      0x8C6239
};

export function supportsWebGL() {
  try {
    const canvas = document.createElement('canvas');
    return !!(window.WebGLRenderingContext
      && (canvas.getContext('webgl2') || canvas.getContext('webgl')));
  } catch (e) {
    return false;
  }
}

/** Tracks everything created so a scene can be torn down without leaking. */
export class Disposables {
  constructor() { this.items = []; }
  track(obj) { this.items.push(obj); return obj; }
  disposeAll() {
    this.items.forEach(item => {
      if (item && typeof item.dispose === 'function') item.dispose();
    });
    this.items.length = 0;
  }
}

export function makeRenderer(canvas, alpha) {
  const renderer = new THREE.WebGLRenderer({
    canvas: canvas,
    antialias: window.devicePixelRatio < 2,
    alpha: !!alpha,
    powerPreference: 'high-performance'
  });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFSoftShadowMap;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.15;
  return renderer;
}

export function addLighting(scene, disposables) {
  const ambient = new THREE.HemisphereLight(0x9CC0FF, 0x101A2E, 1.15);
  scene.add(ambient);

  const key = new THREE.DirectionalLight(0xE6EFFF, 2.3);
  key.position.set(16, 26, 12);
  key.castShadow = true;
  key.shadow.mapSize.set(1024, 1024);
  key.shadow.camera.near = 1;
  key.shadow.camera.far = 90;
  key.shadow.camera.left = -34;
  key.shadow.camera.right = 34;
  key.shadow.camera.top = 34;
  key.shadow.camera.bottom = -34;
  key.shadow.bias = -0.0012;
  scene.add(key);

  const rim = new THREE.DirectionalLight(0x22D3EE, 1.25);
  rim.position.set(-18, 11, -14);
  scene.add(rim);

  const fill = new THREE.PointLight(0x4B86FF, 70, 75, 2);
  fill.position.set(0, 9, 8);
  scene.add(fill);

  const aisle = new THREE.PointLight(0xCFE0FF, 45, 70, 2);
  aisle.position.set(-14, 8.5, -4);
  scene.add(aisle);

  return { ambient, key, rim, fill, aisle };
}

/** Concrete floor with painted bay lines. */
export function buildFloor(scene, d, width, depth) {
  const geo = d.track(new THREE.PlaneGeometry(width, depth));
  const mat = d.track(new THREE.MeshStandardMaterial({
    color: 0x1A2436, roughness: 0.9, metalness: 0.06
  }));
  const floor = new THREE.Mesh(geo, mat);
  floor.rotation.x = -Math.PI / 2;
  floor.receiveShadow = true;
  scene.add(floor);

  const grid = new THREE.GridHelper(Math.max(width, depth), Math.round(Math.max(width, depth) / 4),
    PALETTE.floorLine, PALETTE.floorLine);
  grid.material.opacity = 0.3;
  grid.material.transparent = true;
  d.track(grid.material);
  d.track(grid.geometry);
  grid.position.y = 0.02;
  scene.add(grid);

  return floor;
}

/** Open-sided shell: columns, roof trusses and a back wall. */
export function buildShell(scene, d, width, depth, height) {
  const group = new THREE.Group();
  const steel = d.track(new THREE.MeshStandardMaterial({
    color: 0x46608E, roughness: 0.5, metalness: 0.65
  }));
  const colGeo = d.track(new THREE.BoxGeometry(0.5, height, 0.5));

  const halfW = width / 2;
  const halfD = depth / 2;
  for (let x = -halfW; x <= halfW; x += width / 4) {
    [-halfD, halfD].forEach(z => {
      const col = new THREE.Mesh(colGeo, steel);
      col.position.set(x, height / 2, z);
      col.castShadow = true;
      group.add(col);
    });
  }

  const beamGeo = d.track(new THREE.BoxGeometry(width + 1, 0.42, 0.42));
  [-halfD, halfD].forEach(z => {
    const beam = new THREE.Mesh(beamGeo, steel);
    beam.position.set(0, height, z);
    group.add(beam);
  });

  const trussGeo = d.track(new THREE.BoxGeometry(0.3, 0.3, depth + 1));
  for (let x = -halfW; x <= halfW; x += width / 4) {
    const truss = new THREE.Mesh(trussGeo, steel);
    truss.position.set(x, height, 0);
    group.add(truss);
  }

  const wallGeo = d.track(new THREE.PlaneGeometry(width, height));
  const wallMat = d.track(new THREE.MeshStandardMaterial({
    color: PALETTE.shell, roughness: 0.9, metalness: 0.1, side: THREE.DoubleSide
  }));
  const wall = new THREE.Mesh(wallGeo, wallMat);
  wall.position.set(0, height / 2, -halfD);
  wall.receiveShadow = true;
  group.add(wall);

  scene.add(group);
  return group;
}

/** A run of pallet racking with stock on some bays. */
export function buildRack(d, bays, levels) {
  const group = new THREE.Group();
  const frameMat = d.track(new THREE.MeshStandardMaterial({
    color: 0x3A4F77, roughness: 0.52, metalness: 0.55
  }));
  const bayWidth = 2.6;
  const levelHeight = 1.9;
  const depth = 1.2;
  const uprightGeo = d.track(new THREE.BoxGeometry(0.12, levels * levelHeight, depth));

  for (let b = 0; b <= bays; b++) {
    [-depth / 2, depth / 2].forEach(() => {
      const upright = new THREE.Mesh(uprightGeo, frameMat);
      upright.position.set(b * bayWidth, (levels * levelHeight) / 2, 0);
      upright.castShadow = true;
      group.add(upright);
    });
  }

  const beamGeo = d.track(new THREE.BoxGeometry(bays * bayWidth, 0.1, 0.1));
  for (let l = 1; l <= levels; l++) {
    [-depth / 2, depth / 2].forEach(z => {
      const beam = new THREE.Mesh(beamGeo, frameMat);
      beam.position.set((bays * bayWidth) / 2, l * levelHeight, z);
      group.add(beam);
    });
  }

  const palletMat = d.track(new THREE.MeshStandardMaterial({
    color: 0xC79A68, roughness: 0.8
  }));
  const crateMat = d.track(new THREE.MeshStandardMaterial({
    color: 0xA87748, roughness: 0.75
  }));
  const palletGeo = d.track(new THREE.BoxGeometry(2.1, 0.16, 1.0));
  const crateGeo = d.track(new THREE.BoxGeometry(1.9, 1.25, 0.9));

  for (let b = 0; b < bays; b++) {
    for (let l = 0; l < levels; l++) {
      if (((b * 7 + l * 3) % 5) === 0) continue; // leave some bays empty
      const x = b * bayWidth + bayWidth / 2;
      const y = l * levelHeight + 0.1;
      const pallet = new THREE.Mesh(palletGeo, palletMat);
      pallet.position.set(x, y, 0);
      pallet.castShadow = true;
      group.add(pallet);
      const crate = new THREE.Mesh(crateGeo, crateMat);
      crate.position.set(x, y + 0.72, 0);
      crate.castShadow = true;
      group.add(crate);
    }
  }
  return group;
}

/** Loose pallet stacks on the floor. */
export function buildPalletStack(d, count) {
  const group = new THREE.Group();
  const mat = d.track(new THREE.MeshStandardMaterial({ color: 0xB5824F, roughness: 0.78 }));
  const geo = d.track(new THREE.BoxGeometry(1.5, 0.95, 1.2));
  for (let i = 0; i < count; i++) {
    const box = new THREE.Mesh(geo, mat);
    box.position.set(0, 0.5 + i * 0.98, 0);
    box.rotation.y = (i % 2) * 0.09;
    box.castShadow = true;
    box.receiveShadow = true;
    group.add(box);
  }
  return group;
}

/** Roller shutter doors along the dock face. */
export function buildDockDoors(scene, d, width, depth, count) {
  const group = new THREE.Group();
  const mat = d.track(new THREE.MeshStandardMaterial({
    color: 0x1C2A44, roughness: 0.6, metalness: 0.4
  }));
  const geo = d.track(new THREE.BoxGeometry(3, 3.4, 0.2));
  const spacing = width / (count + 1);
  for (let i = 1; i <= count; i++) {
    const door = new THREE.Mesh(geo, mat);
    door.position.set(-width / 2 + i * spacing, 1.7, -depth / 2 + 0.2);
    door.castShadow = true;
    group.add(door);
  }
  scene.add(group);
  return group;
}

export function onResize(renderer, camera, container) {
  const resize = () => {
    const w = container.clientWidth || window.innerWidth;
    const h = container.clientHeight || window.innerHeight;
    if (w === 0 || h === 0) return;
    renderer.setSize(w, h, false);
    camera.aspect = w / h;
    camera.updateProjectionMatrix();
  };
  resize();
  let frame = null;
  const handler = () => {
    if (frame) cancelAnimationFrame(frame);
    frame = requestAnimationFrame(resize);
  };
  window.addEventListener('resize', handler);
  return () => window.removeEventListener('resize', handler);
}

export { THREE };

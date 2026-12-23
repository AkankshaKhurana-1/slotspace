/**
 * Landing hero: a slowly drifting view of a lit warehouse interior.
 * Decorative, so it never blocks reading: the copy sits over it and the
 * scene is skipped entirely without WebGL or with reduced motion.
 */
import {
  THREE, PALETTE, Disposables, supportsWebGL, makeRenderer,
  addLighting, buildFloor, buildShell, buildRack, buildPalletStack,
  buildDockDoors, onResize
} from '/js/three/warehouse-scene.js';

const container = document.getElementById('heroCanvas');

function fallback() {
  if (!container) return;
  const el = document.createElement('div');
  el.className = 'webgl-fallback';
  container.appendChild(el);
}

if (!container) {
  /* nothing to do */
} else if (!supportsWebGL()) {
  fallback();
} else {
  const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  const d = new Disposables();

  const canvas = document.createElement('canvas');
  container.appendChild(canvas);

  const scene = new THREE.Scene();
  scene.background = new THREE.Color(PALETTE.night);
  scene.fog = new THREE.Fog(0x0A1120, 46, 104);

  const camera = new THREE.PerspectiveCamera(44, 16 / 9, 0.1, 220);
  camera.position.set(22, 11, 24);
  camera.lookAt(0, 4, -2);

  const renderer = makeRenderer(canvas, false);
  d.track(renderer);

  addLighting(scene, d);

  const WIDTH = 54, DEPTH = 40, HEIGHT = 11;
  buildFloor(scene, d, WIDTH, DEPTH);
  buildShell(scene, d, WIDTH, DEPTH, HEIGHT);
  buildDockDoors(scene, d, WIDTH, DEPTH, 4);

  // Three racking runs down the floor.
  const rackPositions = [
    { x: -20, z: -8, bays: 6, levels: 4 },
    { x: -20, z: 2,  bays: 6, levels: 4 },
    { x: -20, z: 12, bays: 5, levels: 3 }
  ];
  rackPositions.forEach(cfg => {
    const rack = buildRack(d, cfg.bays, cfg.levels);
    rack.position.set(cfg.x, 0, cfg.z);
    scene.add(rack);
  });

  // Loose stock in the open bays, marked out as zones.
  const zoneMarks = [
    { x: 9,  z: -10, w: 10, h: 7,  state: 'available' },
    { x: 9,  z: 1,   w: 10, h: 8,  state: 'reserved' },
    { x: 9,  z: 12,  w: 10, h: 6,  state: 'available' },
    { x: 21, z: -4,  w: 7,  h: 10, state: 'pending' }
  ];
  zoneMarks.forEach(z => {
    const geo = d.track(new THREE.PlaneGeometry(z.w, z.h));
    const mat = d.track(new THREE.MeshBasicMaterial({
      color: PALETTE[z.state], transparent: true, opacity: 0.1, side: THREE.DoubleSide
    }));
    const patch = new THREE.Mesh(geo, mat);
    patch.rotation.x = -Math.PI / 2;
    patch.position.set(z.x - 14, 0.05, z.z - 2);
    scene.add(patch);

    const edges = d.track(new THREE.EdgesGeometry(geo));
    const lineMat = d.track(new THREE.LineBasicMaterial({
      color: PALETTE[z.state], transparent: true, opacity: 0.65
    }));
    const outline = new THREE.LineSegments(edges, lineMat);
    outline.rotation.x = -Math.PI / 2;
    outline.position.copy(patch.position);
    outline.position.y = 0.07;
    scene.add(outline);
  });

  [[-2, -10, 3], [1, 2, 2], [-4, 13, 4], [6, -4, 3]].forEach(([x, z, n]) => {
    const stack = buildPalletStack(d, n);
    stack.position.set(x, 0, z);
    scene.add(stack);
  });

  const stopResize = onResize(renderer, camera, container);

  // Slow orbit plus a pointer-led parallax, both small enough to stay calm.
  let pointerX = 0, pointerY = 0;
  if (!reduceMotion) {
    window.addEventListener('pointermove', (e) => {
      pointerX = (e.clientX / window.innerWidth - 0.5) * 2;
      pointerY = (e.clientY / window.innerHeight - 0.5) * 2;
    }, { passive: true });
  }

  const clock = new THREE.Clock();
  let running = true;
  let rafId = null;

  function frame() {
    if (!running) return;
    rafId = requestAnimationFrame(frame);
    const t = reduceMotion ? 0 : clock.getElapsedTime();
    const radius = 31;
    const angle = 0.52 + Math.sin(t * 0.045) * 0.22 + pointerX * 0.06;
    camera.position.x = Math.cos(angle) * radius;
    camera.position.z = Math.sin(angle) * radius;
    camera.position.y = 11.5 + Math.sin(t * 0.08) * 0.9 - pointerY * 0.8;
    camera.lookAt(0, 4.2, -1);
    renderer.render(scene, camera);
  }
  frame();

  // Stop rendering when the hero is off screen or the tab is hidden.
  if ('IntersectionObserver' in window) {
    new IntersectionObserver((entries) => {
      entries.forEach(entry => {
        if (entry.isIntersecting && !running) {
          running = true;
          frame();
        } else if (!entry.isIntersecting) {
          running = false;
          if (rafId) cancelAnimationFrame(rafId);
        }
      });
    }, { threshold: 0.02 }).observe(container);
  }

  document.addEventListener('visibilitychange', () => {
    if (document.hidden) {
      running = false;
      if (rafId) cancelAnimationFrame(rafId);
    } else if (!running) {
      running = true;
      frame();
    }
  });

  window.addEventListener('pagehide', () => {
    running = false;
    if (rafId) cancelAnimationFrame(rafId);
    stopResize();
    d.disposeAll();
  });
}

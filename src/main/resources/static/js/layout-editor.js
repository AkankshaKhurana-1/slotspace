/* Drag zones around the floor plan. Positions are in feet in the SVG's own
   coordinate space, so what the owner arranges is exactly what the customer's
   plan and 3D view draw. Keyboard works too: arrows nudge, shift moves faster. */
(function () {
  'use strict';

  var svg = document.getElementById('layout');
  if (!svg) return;

  var form = document.getElementById('layout-form');
  var saveBtn = document.getElementById('save-layout');
  var note = document.getElementById('layout-note');
  var planW = Number(svg.viewBox.baseVal.width);
  var planH = Number(svg.viewBox.baseVal.height);
  var dirty = false;

  function markDirty() {
    if (dirty) return;
    dirty = true;
    if (saveBtn) saveBtn.disabled = false;
    if (note) note.textContent = 'Unsaved changes.';
  }

  function clamp(v, max) { return Math.max(0, Math.min(v, max)); }

  function place(g, x, y) {
    var w = Number(g.dataset.w) || 0;
    var h = Number(g.dataset.h) || 0;
    x = clamp(x, Math.max(0, planW - w));
    y = clamp(y, Math.max(0, planH - h));
    g.setAttribute('transform', 'translate(' + round(x) + ',' + round(y) + ')');
    var id = g.dataset.zone;
    var fx = document.getElementById('x_' + id);
    var fy = document.getElementById('y_' + id);
    if (fx) fx.value = round(x);
    if (fy) fy.value = round(y);
  }

  function round(v) { return Math.round(v * 10) / 10; }

  /** Pointer position in the SVG's own units, not screen pixels. */
  function toSvg(evt) {
    var r = svg.getBoundingClientRect();
    var vb = svg.viewBox.baseVal;
    // preserveAspectRatio is xMidYMid meet, so work out the drawn box.
    var scale = Math.min(r.width / vb.width, r.height / vb.height);
    var drawnW = vb.width * scale, drawnH = vb.height * scale;
    var offX = r.left + (r.width - drawnW) / 2;
    var offY = r.top + (r.height - drawnH) / 2;
    return { x: (evt.clientX - offX) / scale, y: (evt.clientY - offY) / scale };
  }

  svg.querySelectorAll('.draggable').forEach(function (g) {
    var start = null;

    g.addEventListener('pointerdown', function (e) {
      var t = g.getAttribute('transform') || 'translate(0,0)';
      var m = /translate\(\s*([-\d.]+)[ ,]+([-\d.]+)/.exec(t);
      var p = toSvg(e);
      start = {
        originX: m ? Number(m[1]) : 0,
        originY: m ? Number(m[2]) : 0,
        pointerX: p.x, pointerY: p.y
      };
      g.classList.add('is-dragging');
      g.setPointerCapture(e.pointerId);
      e.preventDefault();
    });

    g.addEventListener('pointermove', function (e) {
      if (!start) return;
      var p = toSvg(e);
      place(g, start.originX + (p.x - start.pointerX),
               start.originY + (p.y - start.pointerY));
      markDirty();
    });

    function end(e) {
      if (!start) return;
      start = null;
      g.classList.remove('is-dragging');
      if (g.hasPointerCapture && g.hasPointerCapture(e.pointerId)) {
        g.releasePointerCapture(e.pointerId);
      }
    }
    g.addEventListener('pointerup', end);
    g.addEventListener('pointercancel', end);

    g.addEventListener('keydown', function (e) {
      var step = e.shiftKey ? 5 : 1;
      var dx = 0, dy = 0;
      if (e.key === 'ArrowLeft') dx = -step;
      else if (e.key === 'ArrowRight') dx = step;
      else if (e.key === 'ArrowUp') dy = -step;
      else if (e.key === 'ArrowDown') dy = step;
      else return;
      e.preventDefault();
      var m = /translate\(\s*([-\d.]+)[ ,]+([-\d.]+)/.exec(g.getAttribute('transform') || '');
      place(g, (m ? Number(m[1]) : 0) + dx, (m ? Number(m[2]) : 0) + dy);
      markDirty();
    });
  });

  if (form) {
    form.addEventListener('submit', function () { dirty = false; });
  }
  window.addEventListener('beforeunload', function (e) {
    if (!dirty) return;
    e.preventDefault();
    e.returnValue = '';
  });

  /* ---- plan / 3D switch ------------------------------------------- */
  document.querySelectorAll('[data-editorview]').forEach(function (btn) {
    btn.addEventListener('click', function () {
      var want = btn.dataset.editorview;
      document.querySelectorAll('[data-editor-panel]').forEach(function (p) {
        p.hidden = p.dataset.editorPanel !== want;
      });
      document.querySelectorAll('[data-editorview]').forEach(function (b) {
        b.classList.toggle('is-on', b === btn);
      });
      // zone-picker.js owns the scene; it exposes a starter for this page.
      if (want === 'three' && window.slotspace && window.slotspace.startZone3D) {
        window.slotspace.startZone3D();
      }
    });
  });

  /* ---- live area hint --------------------------------------------- */
  var len = document.getElementById('lengthFt');
  var wid = document.getElementById('widthFt');
  var hint = document.getElementById('area-hint');
  function area() {
    if (!len || !wid || !hint) return;
    var l = parseFloat(len.value), w = parseFloat(wid.value);
    hint.textContent = (l > 0 && w > 0)
      ? 'Footprint is ' + Math.round(l * w).toLocaleString('en-IN') + ' sq ft.'
      : '';
  }
  if (len) len.addEventListener('input', area);
  if (wid) wid.addEventListener('input', area);
  area();
})();

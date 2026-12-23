/* Remembers which warehouses are being compared while someone looks around.
   The choice lives in this tab only. Without this script the tick boxes on one
   page still work, because they belong to the tray's form. */
(function () {
  'use strict';

  var KEY = 'slotspace.compare', MOST = 4;

  function read() {
    try {
      var list = JSON.parse(sessionStorage.getItem(KEY)) || [];
      return Array.isArray(list) ? list.filter(function (x) { return x && x.slug && x.name; }).slice(0, MOST) : [];
    } catch (e) { return []; }
  }
  function write(list) {
    try { sessionStorage.setItem(KEY, JSON.stringify(list)); } catch (e) { /* private mode: the page still works */ }
  }

  // The comparison page is itself the latest choice.
  var columns = document.querySelectorAll('[data-compare-slug]');
  if (columns.length) {
    write(Array.prototype.map.call(columns, function (c) { return { slug: c.dataset.compareSlug, name: c.dataset.compareName }; }));
  } else if (location.pathname === '/compare') {
    write([]);
  }
  // Removing a column or changing the rows should not throw the reader back to the top.
  document.querySelectorAll('a[data-keep]').forEach(function (a) {
    a.addEventListener('click', function () { try { sessionStorage.setItem(KEY + '.y', String(scrollY)); } catch (e) { /* as above */ } });
  });
  if (location.pathname === '/compare') {
    try {
      var y = sessionStorage.getItem(KEY + '.y');
      sessionStorage.removeItem(KEY + '.y');
      if (y) scrollTo({ top: +y, behavior: 'instant' });
    } catch (e) { /* as above */ }
  }

  var form = document.getElementById('compare-form');
  if (!form) return;
  var said = document.getElementById('compare-said');
  var listEl = document.getElementById('compare-list');
  var button = form.querySelector('button[type=submit]');
  var boxes = Array.prototype.slice.call(document.querySelectorAll('input[name=w][form=compare-form]'));

  function draw() {
    var chosen = read();
    boxes.forEach(function (b) {
      b.checked = chosen.some(function (x) { return x.slug === b.value; });
      b.disabled = !b.checked && chosen.length >= MOST;
      b.closest('.cmp-tick').classList.toggle('is-off', b.disabled);
    });
    form.hidden = chosen.length === 0;
    document.body.classList.toggle('has-tray', chosen.length > 0);
    button.disabled = chosen.length < 2;
    said.textContent = chosen.length < 2 ? 'Choose one more to compare.'
      : chosen.length === MOST ? '4 chosen, the most that fit.' : chosen.length + ' chosen.';
    listEl.textContent = '';
    chosen.forEach(function (x) {
      var li = document.createElement('li'), rm = document.createElement('button');
      li.textContent = x.name;
      rm.type = 'button';
      rm.setAttribute('aria-label', 'Remove ' + x.name);
      rm.textContent = '×';
      rm.addEventListener('click', function () {
        write(read().filter(function (o) { return o.slug !== x.slug; }));
        draw();
        var next = listEl.querySelector('button') || boxes[0];
        if (next) next.focus();
      });
      li.appendChild(rm);
      listEl.appendChild(li);
    });
  }

  boxes.forEach(function (b) {
    b.addEventListener('change', function () {
      var rest = read().filter(function (x) { return x.slug !== b.value; });
      if (b.checked && rest.length < MOST) rest.push({ slug: b.value, name: b.dataset.name });
      write(rest);
      draw();
    });
  });

  // Every choice goes in the address, including those ticked on another page.
  form.addEventListener('submit', function (e) {
    e.preventDefault();
    var q = new URLSearchParams();
    read().forEach(function (x) { q.append('w', x.slug); });
    form.querySelectorAll('input[type=hidden]').forEach(function (i) { q.append(i.name, i.value); });
    location.assign('/compare?' + q.toString());
  });

  window.addEventListener('pageshow', draw);
  draw();
})();

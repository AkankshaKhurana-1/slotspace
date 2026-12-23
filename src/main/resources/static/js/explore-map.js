/* Leaflet map of the current results. Runs only on the map view, after the
   vendored Leaflet bundle has loaded. */
(function () {
  'use strict';

  var el = document.getElementById('map');
  if (!el || typeof L === 'undefined') return;

  var points;
  try {
    points = JSON.parse(el.getAttribute('data-points') || '[]');
  } catch (e) {
    points = [];
  }
  if (!points.length) return;

  var map = L.map(el, { scrollWheelZoom: false });
  L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 18,
    attribution: '© OpenStreetMap contributors'
  }).addTo(map);

  var bounds = [];
  points.forEach(function (p) {
    var marker = L.circleMarker([p.lat, p.lng], {
      radius: 9,
      weight: 2,
      color: '#1F6FEB',
      fillColor: '#3B82F6',
      fillOpacity: p.approximate ? 0.45 : 0.85
    }).addTo(map);

    var price = p.price == null ? '' :
      '<div class="pin-price">from ₹' + Number(p.price).toFixed(2) + ' / sq ft / month</div>';
    var approx = p.approximate
      ? '<div class="pin-note">Approximate location</div>' : '';

    marker.bindPopup(
      '<div class="pin">' +
      '<strong>' + escapeHtml(p.name) + '</strong>' +
      '<div class="pin-city">' + escapeHtml(p.city || '') + '</div>' +
      '<div class="pin-zones">' + p.zones + (p.zones === 1 ? ' zone fits' : ' zones fit') + '</div>' +
      price + approx +
      '<a class="pin-link" href="/warehouses/' + encodeURIComponent(p.slug) + '">View zones</a>' +
      '</div>'
    );
    bounds.push([p.lat, p.lng]);
  });

  if (bounds.length === 1) {
    map.setView(bounds[0], 12);
  } else {
    map.fitBounds(bounds, { padding: [40, 40], maxZoom: 13 });
  }

  // Scroll-wheel zoom only once the map has been clicked, so the page still
  // scrolls normally when the pointer passes over it.
  map.on('click', function () { map.scrollWheelZoom.enable(); });
  map.on('mouseout', function () { map.scrollWheelZoom.disable(); });

  function escapeHtml(s) {
    return String(s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }
})();

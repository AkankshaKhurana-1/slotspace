/* Drag a pin to set the warehouse's position. The fields stay editable, so the
   map is a convenience rather than the only way in. */
(function () {
  'use strict';
  var el = document.getElementById('pick-map');
  if (!el || typeof L === 'undefined') return;

  var latField = document.getElementById('latitude');
  var lngField = document.getElementById('longitude');

  var lat = parseFloat(el.dataset.lat), lng = parseFloat(el.dataset.lng);
  var placed = !isNaN(lat) && !isNaN(lng);
  if (!placed) { lat = 22.9734; lng = 78.6569; }   // centre of India, as a start

  var map = L.map(el, { scrollWheelZoom: false }).setView([lat, lng], placed ? 14 : 4);
  L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 18, attribution: '© OpenStreetMap contributors'
  }).addTo(map);

  var marker = L.marker([lat, lng], { draggable: true }).addTo(map);
  if (!placed) marker.setOpacity(0.55);

  function write(ll) {
    marker.setOpacity(1);
    if (latField) latField.value = ll.lat.toFixed(6);
    if (lngField) lngField.value = ll.lng.toFixed(6);
  }

  marker.on('dragend', function () { write(marker.getLatLng()); });
  map.on('click', function (e) { marker.setLatLng(e.latlng); write(e.latlng); });
  map.on('click', function () { map.scrollWheelZoom.enable(); });

  // Typing coordinates moves the pin, so the two never disagree.
  [latField, lngField].forEach(function (f) {
    if (!f) return;
    f.addEventListener('change', function () {
      var a = parseFloat(latField.value), b = parseFloat(lngField.value);
      if (!isNaN(a) && !isNaN(b)) {
        marker.setLatLng([a, b]).setOpacity(1);
        map.setView([a, b], Math.max(map.getZoom(), 13));
      }
    });
  });
})();

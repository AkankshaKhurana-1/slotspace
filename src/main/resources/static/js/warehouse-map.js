/* A single pin for this warehouse. Approximate positions are drawn as a
   circle over the locality rather than a point, because they are not exact. */
(function () {
  'use strict';
  var el = document.getElementById('wh-map');
  if (!el || typeof L === 'undefined') return;

  var lat = parseFloat(el.dataset.lat), lng = parseFloat(el.dataset.lng);
  if (isNaN(lat) || isNaN(lng)) return;
  var approximate = el.dataset.approx === 'true';

  var map = L.map(el, { scrollWheelZoom: false, zoomControl: true })
             .setView([lat, lng], approximate ? 12 : 15);
  L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 18, attribution: '© OpenStreetMap contributors'
  }).addTo(map);

  if (approximate) {
    L.circle([lat, lng], { radius: 1200, color: '#1F6FEB', weight: 2,
                           fillColor: '#3B82F6', fillOpacity: 0.12 }).addTo(map)
     .bindPopup('Approximate location. The exact address is shared once a booking is confirmed.');
  } else {
    L.marker([lat, lng]).addTo(map).bindPopup(el.dataset.name || 'Warehouse');
  }
})();

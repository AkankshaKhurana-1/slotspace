/* Explore page: the filter drawer on narrow screens, and "use my location". */
(function () {
  'use strict';

  var form = document.getElementById('filters');
  if (!form) return;

  // -- filter drawer -------------------------------------------------
  var toggle = document.getElementById('toggle-filters');
  var aside = document.querySelector('.explore-aside');
  if (toggle && aside) {
    toggle.addEventListener('click', function () {
      var open = aside.classList.toggle('is-open');
      toggle.setAttribute('aria-expanded', String(open));
      if (open) {
        var first = aside.querySelector('input, select, button');
        if (first) first.focus();
      }
    });
    document.addEventListener('keydown', function (e) {
      if (e.key === 'Escape' && aside.classList.contains('is-open')) {
        aside.classList.remove('is-open');
        toggle.setAttribute('aria-expanded', 'false');
        toggle.focus();
      }
    });
  }

  // -- geolocation ---------------------------------------------------
  var geoBtn = document.getElementById('use-location');
  var latField = document.getElementById('f-lat');
  var lngField = document.getElementById('f-lng');
  var radius = document.getElementById('f-radius');
  var note = document.getElementById('geo-note');

  function say(text) {
    if (!note) {
      note = document.createElement('span');
      note.className = 'hint';
      note.id = 'geo-note';
      geoBtn.parentNode.parentNode.appendChild(note);
    }
    note.textContent = text;
  }

  if (geoBtn && latField && lngField) {
    if (!('geolocation' in navigator)) {
      geoBtn.disabled = true;
      geoBtn.title = 'This browser cannot report a position';
    } else {
      geoBtn.addEventListener('click', function () {
        geoBtn.disabled = true;
        var original = geoBtn.textContent;
        geoBtn.textContent = 'Locating…';
        navigator.geolocation.getCurrentPosition(
          function (pos) {
            latField.value = pos.coords.latitude.toFixed(6);
            lngField.value = pos.coords.longitude.toFixed(6);
            if (radius && !radius.value) radius.value = '25';
            geoBtn.textContent = original;
            geoBtn.disabled = false;
            say('Position captured. Apply the filters to search around it.');
          },
          function (err) {
            geoBtn.textContent = original;
            geoBtn.disabled = false;
            say(err.code === err.PERMISSION_DENIED
              ? 'Location permission was refused. Search by city instead.'
              : 'Your position could not be read. Search by city instead.');
          },
          { enableHighAccuracy: false, timeout: 10000, maximumAge: 300000 }
        );
      });
    }
  }

  // -- keep the URL clean --------------------------------------------
  // Build the query ourselves and navigate, rather than disabling empty
  // controls during submit: that interfered with the browser's own
  // submission and left the filters unapplied.
  form.addEventListener('submit', function (e) {
    e.preventDefault();

    // The rail scrolls, so a browser validation bubble can appear off-screen.
    // Bring the offending control into view before reporting it.
    var bad = form.querySelector(':invalid');
    if (bad) {
      var holder = bad.closest('details');
      if (holder) holder.open = true;
      bad.scrollIntoView({ block: 'center' });
      form.reportValidity();
      return;
    }

    var data = new FormData(form);
    var params = new URLSearchParams();
    data.forEach(function (value, key) {
      if (typeof value === 'string' && value.trim() !== '') {
        params.append(key, value);
      }
    });
    params.delete('page');            // a new filter starts at the first page
    var qs = params.toString();
    window.location.assign(form.getAttribute('action') + (qs ? '?' + qs : ''));
  });

  // -- sorting re-runs the search ------------------------------------
  // Bound here rather than with an inline onchange, which the CSP forbids.
  var sortSelect = document.getElementById('sort');
  if (sortSelect) {
    sortSelect.addEventListener('change', function () {
      var hidden = form.querySelector('input[type="hidden"][name="sort"]');
      if (hidden) hidden.value = sortSelect.value;
      if (typeof form.requestSubmit === 'function') {
        form.requestSubmit();
      } else {
        form.dispatchEvent(new Event('submit', { cancelable: true, bubbles: true }));
      }
    });
  }

})();

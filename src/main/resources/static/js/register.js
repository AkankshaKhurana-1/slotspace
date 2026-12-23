/* Company name only concerns owners. The field stays in the DOM for anyone
   without scripting; the server ignores it unless the role is OWNER. */
(function () {
  var field = document.querySelector('[data-owner-only]');
  if (!field) return;
  var radios = document.querySelectorAll('input[name="role"]');
  function sync() {
    var chosen = document.querySelector('input[name="role"]:checked');
    field.hidden = !(chosen && chosen.value === 'OWNER');
  }
  radios.forEach(function (r) { r.addEventListener('change', sync); });
  sync();
})();

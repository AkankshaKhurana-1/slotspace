/* The example chips fill the box rather than searching straight away, so the
   customer can edit one before sending it. */
(function () {
  'use strict';
  var box = document.getElementById('q');
  if (!box) return;

  document.querySelectorAll('.chip[data-example]').forEach(function (chip) {
    chip.addEventListener('click', function () {
      box.value = chip.dataset.example;
      box.focus();
      box.setSelectionRange(box.value.length, box.value.length);
    });
  });
})();

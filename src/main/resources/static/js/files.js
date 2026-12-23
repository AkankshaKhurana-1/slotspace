/* Says so at once when a file is too large or the wrong kind, rather than after
   a slow upload. The server checks again; this is only a courtesy. */
(function () {
  'use strict';
  var MAX = 10 * 1024 * 1024, MAX_TOTAL = 55 * 1024 * 1024;

  document.querySelectorAll('form[data-upload]').forEach(function (form) {
    var input = form.querySelector('input[type=file]');
    var error = form.querySelector('[data-upload-error]');
    var allowed = input.accept.split(',');

    function problem() {
      var total = 0;
      for (var i = 0; i < input.files.length; i++) {
        var f = input.files[i];
        if (allowed.indexOf(f.type) < 0) return f.name + ' is not a kind of file we can use here.';
        if (f.size > MAX) return f.name + ' is larger than 10 MB.';
        total += f.size;
      }
      return total > MAX_TOTAL ? 'That is too much at once. Upload a few at a time.' : '';
    }

    input.addEventListener('change', function () { error.textContent = problem(); });
    form.addEventListener('submit', function (e) {
      error.textContent = problem();
      if (error.textContent) { e.preventDefault(); e.stopImmediatePropagation(); }
    });
  });
})();

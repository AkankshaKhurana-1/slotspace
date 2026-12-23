/* Fetches one answer at a time. Without this file the forms still post. */
(function () {
  'use strict';
  var ask = document.getElementById('ask'), chips = document.getElementById('ask-chip');
  var log = document.getElementById('log'), box = document.getElementById('q');
  var wait = document.getElementById('wait'), trouble = document.getElementById('trouble'), start = document.getElementById('start');
  var busy = false;
  var calm = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  function grow() { box.style.height = 'auto'; box.style.height = box.scrollHeight + 2 + 'px'; }

  function say(text) {
    var p = document.createElement('p');
    p.className = 'alert alert-danger';
    p.textContent = text;
    trouble.replaceChildren(p);
  }

  function send(question, typed) {
    if (busy || !question.trim()) return;
    busy = true;
    trouble.replaceChildren();
    wait.hidden = false;
    var button = ask.querySelector('button');
    button.disabled = true;
    var body = new URLSearchParams({ q: question, _csrf: ask.querySelector('input[name=_csrf]').value });
    fetch(ask.action, { method: 'POST', body: body, headers: { 'X-Requested-With': 'fetch' } })
      .then(function (r) {
        if (r.redirected) { window.location.assign('/login'); return null; }   // signed out meanwhile
        return r.text().then(function (html) {
          var part = new DOMParser().parseFromString(html, 'text/html');
          if (r.status === 422) { say(part.body.textContent.trim()); return; }
          var turn = part.querySelector('.as-turn');
          if (!r.ok || !turn) throw new Error('status ' + r.status);
          turn.classList.add('is-new');
          log.appendChild(document.adoptNode(turn));
          if (start) start.hidden = true;
          document.getElementById('clear').hidden = false;
          if (typed) { box.value = ''; grow(); }
          turn.scrollIntoView({ behavior: calm ? 'auto' : 'smooth', block: 'start' });
        });
      })
      .catch(function () { say('That did not go through. Your question is still in the box, so please try again.'); if (!typed) { box.value = question; grow(); } })
      .finally(function () { busy = false; wait.hidden = true; button.disabled = false; if (typed) box.focus({ preventScroll: true }); });
  }

  ask.addEventListener('submit', function (e) { e.preventDefault(); send(box.value, true); });
  chips.addEventListener('submit', function (e) { e.preventDefault(); if (e.submitter) send(e.submitter.value, false); });
  box.addEventListener('input', grow);
  box.addEventListener('keydown', function (e) {
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); ask.requestSubmit(); }
  });
})();

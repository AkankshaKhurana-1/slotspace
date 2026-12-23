/* SlotSpace front-end behaviour: progressive, no framework, no build step. */
(function () {
  'use strict';

  const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  /* ---------------------------------------------------------- reveals */
  function initReveals() {
    const items = document.querySelectorAll('.reveal');
    if (!items.length) return;
    if (reduceMotion || !('IntersectionObserver' in window)) {
      items.forEach(el => el.classList.add('in'));
      return;
    }
    const io = new IntersectionObserver((entries) => {
      entries.forEach(entry => {
        if (entry.isIntersecting) {
          entry.target.classList.add('in');
          io.unobserve(entry.target);
        }
      });
    }, { rootMargin: '0px 0px -8% 0px', threshold: 0.08 });
    items.forEach(el => io.observe(el));
  }

  /* -------------------------------------------------------- counters */
  function animateCount(el) {
    const target = parseFloat(el.dataset.count);
    if (isNaN(target)) return;
    const decimals = parseInt(el.dataset.decimals || '0', 10);
    const prefix = el.dataset.prefix || '';
    const suffix = el.dataset.suffix || '';
    const fmt = (n) => prefix + n.toLocaleString('en-IN', {
      minimumFractionDigits: decimals, maximumFractionDigits: decimals
    }) + suffix;

    if (reduceMotion) {
      el.textContent = fmt(target);
      return;
    }
    const duration = 1100;
    const start = performance.now();
    function frame(now) {
      const t = Math.min(1, (now - start) / duration);
      const eased = 1 - Math.pow(1 - t, 3);
      const value = target * eased;
      el.textContent = fmt(decimals ? value : Math.round(value));
      if (t < 1) requestAnimationFrame(frame); else el.textContent = fmt(target);
    }
    requestAnimationFrame(frame);
  }

  function initCounters() {
    const counters = document.querySelectorAll('[data-count]');
    if (!counters.length) return;
    if (!('IntersectionObserver' in window)) {
      counters.forEach(animateCount);
      return;
    }
    const io = new IntersectionObserver((entries) => {
      entries.forEach(entry => {
        if (entry.isIntersecting) {
          animateCount(entry.target);
          io.unobserve(entry.target);
        }
      });
    }, { threshold: 0.4 });
    counters.forEach(el => io.observe(el));
  }

  /* -------------------------------------------------------- meters */
  function initMeters() {
    document.querySelectorAll('.meter > span[data-pct]').forEach(bar => {
      const pct = Math.max(0, Math.min(100, parseFloat(bar.dataset.pct) || 0));
      requestAnimationFrame(() => { bar.style.width = pct + '%'; });
    });
  }

  /* ------------------------------------------------------ navigation */
  function initNav() {
    const toggle = document.querySelector('[data-nav-toggle]');
    const nav = document.getElementById('primaryNav');
    if (toggle && nav) {
      toggle.addEventListener('click', () => {
        const open = nav.classList.toggle('open');
        toggle.setAttribute('aria-expanded', String(open));
      });
    }

    const header = document.getElementById('siteHeader');
    if (header) {
      const hero = document.querySelector('.hero');
      const onScroll = () => {
        const y = window.scrollY;
        header.classList.toggle('scrolled', y > 8);
        if (hero) {
          header.classList.toggle('over-hero', y < hero.offsetHeight - 90);
        }
      };
      onScroll();
      window.addEventListener('scroll', onScroll, { passive: true });
    }
  }

  /* ----------------------------------------------------------- menus */
  function initMenus() {
    document.querySelectorAll('[data-menu]').forEach(menu => {
      const trigger = menu.querySelector('[data-menu-trigger]');
      if (!trigger) return;
      trigger.addEventListener('click', (e) => {
        e.stopPropagation();
        const open = menu.classList.toggle('open');
        trigger.setAttribute('aria-expanded', String(open));
      });
    });
    document.addEventListener('click', () => {
      document.querySelectorAll('[data-menu].open').forEach(m => {
        m.classList.remove('open');
        const t = m.querySelector('[data-menu-trigger]');
        if (t) t.setAttribute('aria-expanded', 'false');
      });
    });
    document.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') {
        document.querySelectorAll('[data-menu].open').forEach(m => m.classList.remove('open'));
      }
    });
  }

  /* ---------------------------------------------------------- dialogs */
  function initDialogs() {
    document.querySelectorAll('[data-dialog-open]').forEach(btn => {
      btn.addEventListener('click', () => {
        const dlg = document.getElementById(btn.dataset.dialogOpen);
        if (dlg && typeof dlg.showModal === 'function') dlg.showModal();
      });
    });
    document.querySelectorAll('[data-dialog-close]').forEach(btn => {
      btn.addEventListener('click', () => {
        const dlg = btn.closest('dialog');
        if (dlg) dlg.close();
      });
    });
  }

  /* ------------------------------------------------- csrf-aware fetch */
  window.slotspace = window.slotspace || {};
  window.slotspace.postJson = function (url, body) {
    const token = document.querySelector('meta[name="_csrf"]');
    const header = document.querySelector('meta[name="_csrf_header"]');
    const headers = { 'Content-Type': 'application/json' };
    if (token && header && header.content) headers[header.content] = token.content;
    return fetch(url, {
      method: 'POST',
      headers: headers,
      body: JSON.stringify(body || {}),
      credentials: 'same-origin'
    }).then(async (res) => {
      const text = await res.text();
      let data = null;
      try { data = text ? JSON.parse(text) : null; } catch (e) { data = { message: text }; }
      if (!res.ok) throw Object.assign(new Error((data && data.message) || res.statusText), { status: res.status, data });
      return data;
    });
  };

  window.slotspace.escape = function (value) {
    const d = document.createElement('div');
    d.textContent = value == null ? '' : String(value);
    return d.innerHTML;
  };

  window.slotspace.reduceMotion = reduceMotion;

  /* ---------------------------------------------------- submit guards */
  function initSubmitGuards() {
    document.querySelectorAll('form[data-guard]').forEach(form => {
      form.addEventListener('submit', () => {
        const btn = form.querySelector('[type="submit"]');
        if (btn && !btn.disabled) {
          btn.dataset.label = btn.innerHTML;
          btn.classList.add('is-disabled');
          btn.innerHTML = '<span class="spinner"></span> Working';
        }
      });
    });
  }

  document.addEventListener('DOMContentLoaded', function () {
    initNav();
    initMenus();
    initReveals();
    initCounters();
    initMeters();
    initDialogs();
    initSubmitGuards();
  });
})();

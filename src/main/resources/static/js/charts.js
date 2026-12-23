/* Draws each chart from the table beneath it, so the two cannot disagree. */
(function () {
  'use strict';
  if (typeof Chart === 'undefined') {   // the figures are still in the tables
    document.querySelectorAll('.chart details').forEach(function (d) { d.open = true; });
    document.querySelectorAll('.chart .plot').forEach(function (p) { p.hidden = true; });
    return;
  }
  var css = getComputedStyle(document.documentElement);
  function token(name) { return css.getPropertyValue(name).trim(); }
  // Blue and orange: checked for colour-blind separation and contrast on white.
  var SERIES = ['#2B6BFF', '#EB6834'];
  var ink = token('--text-secondary'), strong = token('--text'), grid = token('--border'), surface = token('--surface');

  Chart.defaults.font.family = getComputedStyle(document.body).fontFamily;
  Chart.defaults.font.size = 12;
  Chart.defaults.color = ink;
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) Chart.defaults.animation = false;

  var whole = new Intl.NumberFormat('en-IN');
  var rupees = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });
  function lakhs(v) {   // axis only; the tooltip and the table are exact
    if (v >= 1e7) return '₹' + +(v / 1e7).toFixed(2) + ' crore';
    if (v >= 1e5) return '₹' + +(v / 1e5).toFixed(2) + ' lakh';
    return '₹' + whole.format(v);
  }
  var KIND = {
    money: { axis: lakhs, exact: function (v) { return rupees.format(v); } },
    count: { axis: function (v) { return whole.format(v); }, exact: function (v) { return whole.format(v); }, integer: true },
    percent: { axis: function (v) { return v + '%'; }, exact: function (v) { return v + '%'; }, max: 100 }
  };

  document.querySelectorAll('figure[data-chart]').forEach(function (figure) {
    var canvas = figure.querySelector('canvas');
    if (!canvas) return;
    var kind = KIND[figure.dataset.chart];
    var stacked = figure.dataset.stacked !== undefined;
    var heads = Array.from(figure.querySelectorAll('thead th'));
    var rows = Array.from(figure.querySelectorAll('tbody tr'));
    var sets = heads.map(function (h, column) { return { h: h, column: column }; })
      .filter(function (x) { return x.h.dataset.series !== undefined; })
      .map(function (x) {
        var colour = SERIES[+x.h.dataset.series];
        return {
          label: x.h.textContent, backgroundColor: colour, hoverBackgroundColor: colour + 'D0',
          data: rows.map(function (r) { var v = r.cells[x.column].dataset.v; return v ? Number(v) : null; }),
          maxBarThickness: 24, borderSkipped: 'bottom', borderColor: surface, categoryPercentage: 0.7, barPercentage: 1,
          // Only the top of a stack is rounded, and a sliver of surface keeps its parts apart.
          borderRadius: function (c) {
            var covered = stacked && c.chart.data.datasets.slice(c.datasetIndex + 1).some(function (d) { return d.data[c.dataIndex] > 0; });
            return covered ? 0 : { topLeft: 4, topRight: 4 };
          },
          borderWidth: stacked ? { top: 2, left: 0, right: 0, bottom: 0 } : { left: 1, right: 1, top: 0, bottom: 0 }
        };
      });
    new Chart(canvas, {
      type: 'bar',
      data: { labels: rows.map(function (r) { return r.cells[0].textContent; }), datasets: sets },
      options: {
        maintainAspectRatio: false,
        interaction: { mode: 'index', intersect: false },
        scales: {
          x: { stacked: stacked, grid: { display: false }, border: { color: grid }, ticks: { maxRotation: 0, autoSkipPadding: 12 } },
          y: { stacked: stacked, beginAtZero: true, max: kind.max, border: { display: false }, grid: { color: grid },
               ticks: { maxTicksLimit: 6, precision: kind.integer ? 0 : undefined, callback: kind.axis } }
        },
        plugins: {
          legend: { display: sets.length > 1, position: 'top', align: 'start',
                    labels: { boxWidth: 12, boxHeight: 12, borderRadius: 3, useBorderRadius: true, color: ink, padding: 16 } },
          tooltip: { backgroundColor: surface, titleColor: ink, bodyColor: strong, borderColor: token('--border-strong'), borderWidth: 1,
                     padding: 12, cornerRadius: 8, boxWidth: 12, boxHeight: 3, bodyFont: { weight: 600 },
                     callbacks: { label: function (c) { return ' ' + kind.exact(c.parsed.y) + '  ' + c.dataset.label; } } }
        }
      }
    });
  });
})();

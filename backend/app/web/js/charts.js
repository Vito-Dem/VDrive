// Grafici SVG essenziali: un asse, segni sottili, griglia leggera e tooltip al passaggio.
import { clear, h, s } from './dom.js';

const SERIES = 'var(--series-1)';
const SERIES_COLORS = [SERIES, 'var(--series-2)'];
// Rampa sequenziale blu per il tema scuro: dal valore basso, vicino alla superficie, al più chiaro.
const RAMP = ['#104281', '#184f95', '#1c5cab', '#256abf', '#2a78d6', '#3987e5', '#5598e7', '#6da7ec', '#86b6ef'];

/* ---------- tooltip ---------- */

let tooltipElement;

function tooltip() {
  if (!tooltipElement) {
    tooltipElement = h('div', { class: 'tooltip', role: 'status', 'aria-live': 'polite' });
    document.body.append(tooltipElement);
  }
  return tooltipElement;
}

export function showTooltip(event, title, rows = []) {
  const element = tooltip();
  element.replaceChildren(
    h('div', { class: 'tooltip-title' }, title),
    ...rows.map(([label, value]) => h('div', { class: 'tooltip-row' }, h('span', {}, label), h('strong', {}, value))),
  );
  element.classList.add('visible');
  const { innerWidth, innerHeight } = window;
  const box = element.getBoundingClientRect();
  let x = event.clientX + 14;
  let y = event.clientY + 14;
  if (x + box.width > innerWidth - 8) x = event.clientX - box.width - 14;
  if (y + box.height > innerHeight - 8) y = event.clientY - box.height - 14;
  element.style.transform = `translate(${Math.max(8, x)}px, ${Math.max(8, y)}px)`;
}

export function hideTooltip() {
  tooltipElement?.classList.remove('visible');
}

/* ---------- utilità ---------- */

function responsive(container, draw) {
  // Primo disegno subito: ResizeObserver non scatta finché la scheda non è visibile.
  let lastWidth = Math.floor(container.clientWidth);
  if (lastWidth > 0) draw(lastWidth);
  const observer = new ResizeObserver(([entry]) => {
    const width = Math.floor(entry.contentRect.width);
    if (width > 0 && width !== lastWidth) {
      lastWidth = width;
      draw(width);
    }
  });
  observer.observe(container);
}

function niceTicks(min, max, count = 4) {
  if (!(max > min)) max = min + 1;
  const raw = (max - min) / count;
  const magnitude = 10 ** Math.floor(Math.log10(raw));
  const step = [1, 2, 2.5, 5, 10].map((m) => m * magnitude).find((value) => value >= raw);
  const low = Math.floor(min / step) * step;
  const high = Math.ceil(max / step) * step;
  const ticks = [];
  for (let value = low; value <= high + step / 2; value += step) ticks.push(Number(value.toFixed(10)));
  return ticks;
}

function roundedTopBar(x, y, width, height, baseline) {
  const r = Math.min(4, width / 2, height);
  return `M${x},${baseline}V${y + r}Q${x},${y} ${x + r},${y}H${x + width - r}Q${x + width},${y} ${x + width},${y + r}V${baseline}Z`;
}

/* ---------- barre verticali (periodi) ---------- */

// Legenda per i grafici con due serie, nello stesso ordine di `values`.
export function seriesLegend(...labels) {
  return h(
    'div',
    { class: 'legend series-legend' },
    labels.map((label, index) => h('span', { class: 'legend-item' }, h('span', { class: 'legend-swatch', style: `background:${SERIES_COLORS[index]}` }), label)),
  );
}

// Ogni elemento ha `value`, oppure `values` per affiancare due serie.
export function barChart(container, { items, format, height = 220 }) {
  const margin = { top: 12, right: 4, bottom: 26, left: 48 };
  responsive(container, (width) => {
    const plotWidth = width - margin.left - margin.right;
    const plotHeight = height - margin.top - margin.bottom;
    const groups = items.map((item) => item.values ?? [item.value]);
    const size = Math.max(1, ...groups.map((group) => group.length));
    const ticks = niceTicks(0, Math.max(...groups.flat().map((value) => value ?? 0), 0));
    const top = ticks.at(-1);
    const y = (value) => margin.top + plotHeight - (value / top) * plotHeight;
    const band = plotWidth / Math.max(items.length, 1);
    const barWidth = Math.max(2, Math.min(40, (band - 2) / size - (size - 1) * 2));
    const labelEvery = Math.ceil(items.length / Math.max(1, Math.floor(plotWidth / 64)));
    const baseline = y(0);

    const bars = groups.map((group, index) => {
      const left = margin.left + index * band + (band - barWidth * size - 2 * (size - 1)) / 2;
      return group.map((value, series) => {
        if (value === null || value === undefined || value <= 0) return null;
        const x = left + series * (barWidth + 2);
        return s('path', { class: 'bar', d: roundedTopBar(x, y(value), barWidth, baseline - y(value), baseline), fill: SERIES_COLORS[series] });
      });
    });

    const svg = s(
      'svg',
      { width, height, viewBox: `0 0 ${width} ${height}`, role: 'img', 'aria-label': container.dataset.label || '' },
      ticks.map((tick) =>
        s(
          'g',
          {},
          s('line', { class: 'grid', x1: margin.left, x2: width - margin.right, y1: y(tick), y2: y(tick) }),
          s('text', { class: 'axis-label', x: margin.left - 8, y: y(tick) + 4, 'text-anchor': 'end' }, format(tick)),
        ),
      ),
      s('line', { class: 'baseline', x1: margin.left, x2: width - margin.right, y1: baseline, y2: baseline }),
      bars,
      items.map((item, index) =>
        index % labelEvery === 0
          ? s('text', { class: 'axis-label', x: margin.left + index * band + band / 2, y: height - 8, 'text-anchor': 'middle' }, item.label)
          : null,
      ),
    );

    let active = -1;
    svg.addEventListener('pointermove', (event) => {
      const box = svg.getBoundingClientRect();
      const index = Math.floor((event.clientX - box.left - margin.left) / band);
      if (index < 0 || index >= items.length) {
        hideTooltip();
        return;
      }
      if (index !== active) {
        bars.forEach((group, i) => group.forEach((bar) => bar?.classList.toggle('dimmed', i !== index)));
        active = index;
      }
      showTooltip(event, items[index].title, items[index].rows);
    });
    svg.addEventListener('pointerleave', () => {
      bars.flat().forEach((bar) => bar?.classList.remove('dimmed'));
      active = -1;
      hideTooltip();
    });
    clear(container).append(svg);
  });
}

/* ---------- linee nel tempo (viaggio), con mirino condiviso ---------- */

export function lineGroup() {
  const charts = new Set();
  return {
    add: (chart) => charts.add(chart),
    show: (t) => charts.forEach((chart) => chart.show(t)),
    hide: () => charts.forEach((chart) => chart.hide()),
  };
}

export function lineChart(container, { points, domain, format, group, readout, height = 140 }) {
  const margin = { top: 10, right: 8, bottom: 24, left: 48 };
  const valid = points.filter((point) => point.v !== null && point.v !== undefined);
  const [t0, t1] = domain;
  let current = null;

  const chart = {
    show(t) {
      if (!current) return;
      const point = nearest(valid, t);
      if (!point) return;
      current.cross.setAttribute('x1', current.x(point.t));
      current.cross.setAttribute('x2', current.x(point.t));
      current.dot.setAttribute('cx', current.x(point.t));
      current.dot.setAttribute('cy', current.y(point.v));
      current.layer.classList.add('visible');
      readout.textContent = `${format(point.v)} · ${new Intl.DateTimeFormat('it-IT', { hour: '2-digit', minute: '2-digit', second: '2-digit', timeZone: 'Europe/Rome' }).format(point.t)}`;
    },
    hide() {
      current?.layer.classList.remove('visible');
      readout.textContent = '';
    },
  };
  group.add(chart);

  responsive(container, (width) => {
    const plotWidth = width - margin.left - margin.right;
    const plotHeight = height - margin.top - margin.bottom;
    const values = valid.map((point) => point.v);
    const ticks = niceTicks(Math.min(...values), Math.max(...values), 3);
    const [low, high] = [ticks[0], ticks.at(-1)];
    const x = (t) => margin.left + ((t - t0) / Math.max(1, t1 - t0)) * plotWidth;
    const y = (v) => margin.top + plotHeight - ((v - low) / (high - low || 1)) * plotHeight;

    let d = '';
    let previous = null;
    for (const point of points) {
      if (point.v === null || point.v === undefined) {
        previous = null;
        continue;
      }
      const gap = previous && point.t - previous.t > 30_000;
      d += `${!previous || gap ? 'M' : 'L'}${x(point.t).toFixed(1)},${y(point.v).toFixed(1)}`;
      previous = point;
    }

    const timeTicks = niceTimeTicks(t0, t1, Math.max(2, Math.floor(plotWidth / 90)));
    const cross = s('line', { class: 'crosshair', y1: margin.top, y2: margin.top + plotHeight });
    const dot = s('circle', { class: 'crosshair-dot', r: 4 });
    const layer = s('g', { class: 'crosshair-layer' }, cross, dot);
    const svg = s(
      'svg',
      { width, height, viewBox: `0 0 ${width} ${height}`, role: 'img', 'aria-label': container.dataset.label || '' },
      ticks.map((tick) =>
        s(
          'g',
          {},
          s('line', { class: 'grid', x1: margin.left, x2: width - margin.right, y1: y(tick), y2: y(tick) }),
          s('text', { class: 'axis-label', x: margin.left - 8, y: y(tick) + 4, 'text-anchor': 'end' }, format(tick, true)),
        ),
      ),
      timeTicks.map((t) =>
        s('text', { class: 'axis-label', x: x(t), y: height - 6, 'text-anchor': 'middle' }, new Intl.DateTimeFormat('it-IT', { hour: '2-digit', minute: '2-digit', timeZone: 'Europe/Rome' }).format(t)),
      ),
      s('path', { class: 'line', d, stroke: SERIES }),
      layer,
    );
    current = { x, y, cross, dot, layer };
    svg.addEventListener('pointermove', (event) => {
      const box = svg.getBoundingClientRect();
      const ratio = (event.clientX - box.left - margin.left) / plotWidth;
      if (ratio < 0 || ratio > 1) return group.hide();
      group.show(t0 + ratio * (t1 - t0));
    });
    svg.addEventListener('pointerleave', () => group.hide());
    clear(container).append(svg);
  });
}

function nearest(points, t) {
  let low = 0;
  let high = points.length - 1;
  if (high < 0) return null;
  while (low < high) {
    const middle = (low + high) >> 1;
    if (points[middle].t < t) low = middle + 1;
    else high = middle;
  }
  const before = points[low - 1];
  return before && t - before.t < points[low].t - t ? before : points[low];
}

function niceTimeTicks(t0, t1, count) {
  const minute = 60_000;
  const step = [1, 2, 5, 10, 15, 30, 60, 120, 240].map((m) => m * minute).find((value) => (t1 - t0) / value <= count) ?? 480 * minute;
  const ticks = [];
  for (let t = Math.ceil(t0 / step) * step; t <= t1; t += step) ticks.push(t);
  return ticks;
}

/* ---------- barre orizzontali (distribuzioni) ---------- */

export function hbarChart(container, { items }) {
  const total = items.reduce((sum, item) => sum + item.value, 0);
  const max = Math.max(...items.map((item) => item.value), 1);
  clear(container).append(
    h(
      'div',
      { class: 'hbars' },
      items.map((item) => {
        const share = total ? (item.value / total) * 100 : 0;
        const row = h(
          'div',
          { class: 'hbar-row' },
          h('span', { class: 'hbar-label' }, item.label),
          h('span', { class: 'hbar-track' }, h('span', { class: 'hbar-fill', style: `width:${(item.value / max) * 100}%` })),
          h('span', { class: 'hbar-value' }, `${share.toLocaleString('it-IT', { maximumFractionDigits: share < 10 ? 1 : 0 })}%`),
        );
        row.addEventListener('pointermove', (event) => showTooltip(event, item.label, item.rows ?? [['Quota del tempo', `${share.toFixed(1)}%`]]));
        row.addEventListener('pointerleave', hideTooltip);
        return row;
      }),
    ),
  );
}

/* ---------- mappa di calore giorno × ora ---------- */

const WEEKDAYS = ['Lun', 'Mar', 'Mer', 'Gio', 'Ven', 'Sab', 'Dom'];

export function heatmap(container, { cells, format, describe }) {
  const max = Math.max(...cells.flat().map((cell) => cell.value), 0);
  const margin = { top: 4, left: 36, bottom: 22 };
  responsive(container, (width) => {
    const size = Math.max(8, Math.min(28, Math.floor((width - margin.left) / 24)));
    const gap = size > 12 ? 2 : 1;
    const height = margin.top + size * 7 + margin.bottom;
    const svg = s('svg', { width, height, viewBox: `0 0 ${width} ${height}`, role: 'img', 'aria-label': container.dataset.label || '' });
    cells.forEach((row, day) => {
      svg.append(s('text', { class: 'axis-label', x: margin.left - 8, y: margin.top + day * size + size / 2 + 4, 'text-anchor': 'end' }, WEEKDAYS[day]));
      row.forEach((cell, hour) => {
        const level = cell.value > 0 ? Math.min(RAMP.length - 1, Math.floor((cell.value / max) * RAMP.length)) : -1;
        const rect = s('rect', {
          class: 'cell',
          x: margin.left + hour * size,
          y: margin.top + day * size,
          width: size - gap,
          height: size - gap,
          rx: 2,
          fill: level < 0 ? 'var(--surface-high)' : RAMP[level],
        });
        rect.addEventListener('pointermove', (event) => showTooltip(event, `${WEEKDAYS[day]} ${hour}:00–${hour + 1}:00`, describe(cell)));
        rect.addEventListener('pointerleave', hideTooltip);
        svg.append(rect);
      });
    });
    for (let hour = 0; hour < 24; hour += size > 14 ? 3 : 6) {
      svg.append(s('text', { class: 'axis-label', x: margin.left + hour * size + size / 2, y: height - 6, 'text-anchor': 'middle' }, `${hour}`));
    }
    clear(container).append(
      svg,
      h(
        'div',
        { class: 'ramp-legend' },
        h('span', {}, 'Meno'),
        RAMP.map((color) => h('span', { class: 'ramp-step', style: `background:${color}` })),
        h('span', {}, `Più (${format(max)})`),
      ),
    );
  });
}

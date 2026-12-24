import { api, query } from '../api.js';
import { barChart, hbarChart, heatmap } from '../charts.js';
import { h } from '../dom.js';
import { TIME_ZONE, date, duration, euro, num, periodLabel } from '../format.js';
import { card, empty, faultDescription, stateBadge, tile, tiles } from '../ui.js';

export const PERIODS = [
  { id: '7g', label: '7 giorni', days: 7, bucket: 'day' },
  { id: '30g', label: '30 giorni', days: 30, bucket: 'day' },
  { id: '90g', label: '90 giorni', days: 90, bucket: 'week' },
  { id: '12m', label: '12 mesi', days: 365, bucket: 'month' },
  { id: 'tutto', label: 'Tutto', days: null, bucket: 'month' },
];
const BUCKET_NAMES = { day: 'giorno', week: 'settimana', month: 'mese' };

export function periodRange(period) {
  const end = new Date();
  const start = period.days ? new Date(end.getTime() - period.days * 86_400_000) : new Date('2000-01-01T00:00:00Z');
  return { start, end };
}

export async function overviewPage(params) {
  const period = PERIODS.find((item) => item.id === params.get('periodo')) ?? PERIODS[1];
  const { start, end } = periodRange(period);
  const range = { from: start, to: end, tz: TIME_ZONE };
  const [summary, series, distribution, fuelLogs, faults] = await Promise.all([
    api(`/stats${query({ from: start, to: end })}`),
    api(`/stats/series${query({ ...range, bucket: period.bucket })}`),
    api(`/stats/distribution${query(range)}`),
    api('/fuel-logs?limit=500'),
    api('/dtc-events?limit=500'),
  ]);

  const filter = h(
    'div',
    { class: 'filters', role: 'group', 'aria-label': 'Periodo' },
    PERIODS.map((item) =>
      h('a', { class: `chip${item === period ? ' selected' : ''}`, href: `#/?periodo=${item.id}`, 'aria-current': item === period ? 'true' : null }, item.label),
    ),
  );

  if (summary.trips === 0) {
    return [h('div', { class: 'page-header' }, h('h1', {}, 'Panoramica'), filter), empty('Nessun viaggio registrato in questo periodo.')];
  }

  const periodLogs = fuelLogs.filter((log) => new Date(log.filled_at) >= start && new Date(log.filled_at) < end);
  const spent = periodLogs.reduce((sum, log) => sum + (log.total_eur ?? 0), 0);
  // Un codice per riga: gli eventi arrivano dal più recente, quindi il primo è l'ultimo stato.
  const recentFaults = [];
  for (const fault of faults.filter((event) => new Date(event.observed_at) >= start)) {
    const known = recentFaults.find((entry) => entry.code === fault.code);
    if (known) known.count += 1;
    else recentFaults.push({ ...fault, count: 1 });
  }

  const kpis = tiles(
    tile('Distanza', num(summary.distance_km, summary.distance_km < 100 ? 1 : 0), 'km'),
    tile('Viaggi', num(summary.trips)),
    tile('Alla guida', duration(summary.duration_s)),
    tile('Velocità media', num(summary.average_kmh), 'km/h', 'Solo con l’auto in movimento'),
    tile('Velocità massima', num(summary.max_kmh), 'km/h'),
    tile('Al minimo', num(summary.idle_pct, 1), '%', 'Motore acceso, auto ferma'),
    tile('Consumo dai viaggi', num(summary.trip_liters_per_100km, 1), 'l/100 km', summary.trip_fuel_estimated ? 'Stimato dal flusso d’aria' : 'Dalla centralina'),
    tile('Consumo reale', num(summary.real_liters_per_100km, 1), 'l/100 km', summary.real_liters_per_100km ? 'Dai pieni registrati' : 'Servono due pieni con litri e chilometri'),
    tile('Spesa carburante', euro(spent), '', `${periodLogs.length} rifornimenti`),
  );

  const bucketName = BUCKET_NAMES[period.bucket];
  const distanceItems = series.map((point) => ({
    label: periodLabel(point.period, period.bucket),
    value: point.distance_km,
    title: periodLabel(point.period, period.bucket, true),
    rows: [
      ['Distanza', `${num(point.distance_km, 1)} km`],
      ['Viaggi', num(point.trips)],
      ['Alla guida', duration(point.duration_s)],
      ['Velocità media', `${num(point.average_kmh)} km/h`],
    ],
  }));
  const fuelSeries = series.filter((point) => point.liters_per_100km !== null);
  const fuelItems = fuelSeries.map((point) => ({
    label: periodLabel(point.period, period.bucket),
    value: point.liters_per_100km,
    title: periodLabel(point.period, period.bucket, true),
    rows: [
      ['Consumo', `${num(point.liters_per_100km, 1)} l/100 km`],
      ['Carburante', `${num(point.fuel_l, 1)} l`],
    ],
  }));

  const distanceChart = h('div', { class: 'chart', 'data-label': `Chilometri per ${bucketName}` });
  const fuelChart = h('div', { class: 'chart', 'data-label': `Consumo per ${bucketName}` });
  const speedChart = h('div', { class: 'chart' });
  const rpmChart = h('div', { class: 'chart' });
  const slotChart = h('div', { class: 'chart', 'data-label': 'Chilometri per giorno della settimana e ora di partenza' });

  const sampleCount = distribution.speed.reduce((sum, band) => sum + band.samples, 0);
  const slots = Array.from({ length: 7 }, () => Array.from({ length: 24 }, () => ({ value: 0, trips: 0 })));
  for (const slot of distribution.slots) slots[slot.weekday - 1][slot.hour] = { value: slot.distance_km, trips: slot.trips };

  const content = [
    h('div', { class: 'page-header' }, h('h1', {}, 'Panoramica'), filter),
    kpis,
    h(
      'div',
      { class: 'grid' },
      card(`Chilometri per ${bucketName}`, {
        wide: true,
        body: distanceChart,
        table: {
          columns: [{ label: 'Periodo' }, { label: 'Viaggi', numeric: true }, { label: 'Km', numeric: true }, { label: 'Tempo', numeric: true }],
          rows: series.map((point) => ({ cells: [periodLabel(point.period, period.bucket, true), num(point.trips), num(point.distance_km, 1), duration(point.duration_s)] })),
        },
      }),
      card(`Consumo per ${bucketName}`, {
        subtitle: summary.trip_fuel_estimated ? 'Litri ogni 100 km, stimati dai dati del motore' : 'Litri ogni 100 km',
        body: fuelItems.length ? fuelChart : empty('L’auto non ha fornito dati sul consumo.'),
        table: fuelItems.length && {
          columns: [{ label: 'Periodo' }, { label: 'l/100 km', numeric: true }, { label: 'Litri', numeric: true }],
          rows: fuelSeries.map((point) => ({ cells: [periodLabel(point.period, period.bucket, true), num(point.liters_per_100km, 1), num(point.fuel_l, 1)] })),
        },
      }),
      card('Velocità', {
        subtitle: 'Quota del tempo di viaggio in ogni fascia',
        body: sampleCount ? speedChart : empty('Nessun dato di velocità.'),
      }),
      card('Giri motore', {
        subtitle: 'Quota del tempo con il motore acceso',
        body: rpmChart,
      }),
      card('Quando guidi', {
        subtitle: 'Chilometri per giorno e ora di partenza',
        body: slotChart,
      }),
      card('Errori nel periodo', {
        body: recentFaults.length
          ? h(
              'ul',
              { class: 'fault-list' },
              recentFaults.slice(0, 6).map((fault) =>
                h(
                  'li',
                  {},
                  h('a', { href: '#/errori' }, h('strong', { class: 'code' }, fault.code), ' ', faultDescription(fault.code)),
                  h('span', { class: 'muted' }, fault.count > 1 ? `${fault.count} volte, ultima il ${date(fault.observed_at)}` : date(fault.observed_at)),
                  stateBadge(fault.state),
                ),
              ),
            )
          : h('div', { class: 'ok-state' }, h('span', { 'aria-hidden': 'true' }, '✓'), ' Nessun errore rilevato'),
      }),
    ),
  ];

  // Dopo che il router ha inserito il contenuto nella pagina; a differenza di
  // requestAnimationFrame funziona anche con la scheda in secondo piano.
  setTimeout(() => {
    barChart(distanceChart, { items: distanceItems, format: (value) => `${num(value)} km` });
    if (fuelItems.length) barChart(fuelChart, { items: fuelItems, format: (value) => num(value, value < 10 ? 1 : 0) });
    if (sampleCount) hbarChart(speedChart, { items: distribution.speed.map((band) => ({ label: band.label, value: band.samples })) });
    const running = distribution.rpm.slice(1);
    if (running.some((band) => band.samples)) hbarChart(rpmChart, { items: running.map((band) => ({ label: band.label, value: band.samples })) });
    else rpmChart.replaceWith(empty('Nessun dato sui giri motore.'));
    heatmap(slotChart, {
      cells: slots,
      format: (value) => `${num(value)} km`,
      describe: (cell) => [['Viaggi', num(cell.trips)], ['Distanza', `${num(cell.value, 1)} km`]],
    });
  });
  return content;
}

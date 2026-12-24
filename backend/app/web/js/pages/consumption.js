import { api, query } from '../api.js';
import { barChart, seriesLegend } from '../charts.js';
import { h } from '../dom.js';
import { TIME_ZONE, date, dayKey, euro, num, periodLabel, shortDate } from '../format.js';
import { card, dataTable, empty, tile, tiles } from '../ui.js';

const RANGES = [
  { id: '3m', label: '3 mesi', days: 91 },
  { id: '12m', label: '12 mesi', days: 365 },
  { id: 'tutto', label: 'Tutto', days: null },
];
const ISSUES = {
  liters: 'Mancano i litri',
  trips: 'Viaggi non registrati',
  estimate: 'Viaggi senza stima',
};

const signed = (value, digits = 0) => `${value > 0 ? '+' : value < 0 ? '−' : ''}${num(Math.abs(value), digits)}`;
const per100 = (liters, km) => (liters !== null && km ? (liters / km) * 100 : null);

// Giorno "AAAA-MM-GG" spostato di `days`: si calcola in UTC, quindi il cambio dell'ora non conta.
const shiftDay = (day, days) => new Date(Date.parse(`${day}T12:00:00Z`) + days * 86_400_000).toISOString().slice(0, 10);

function currentWeek() {
  const today = dayKey(Date.now());
  const weekday = (new Date(`${today}T12:00:00Z`).getUTCDay() + 6) % 7;
  return shiftDay(today, -weekday);
}

// Prezzo dell'ultimo rifornimento entro la fine della settimana, oppure del primo conosciuto.
function priceFor(week, logs) {
  const end = shiftDay(week, 7);
  return (logs.findLast((log) => dayKey(log.filled_at) < end) ?? logs[0])?.price_eur_l ?? null;
}

export async function consumptionPage(params) {
  const range = RANGES.find((item) => item.id === params.get('periodo')) ?? RANGES[0];
  const [consumption, series, fuelLogs] = await Promise.all([
    api('/stats/consumption'),
    api(`/stats/series${query({ from: new Date('2000-01-01T00:00:00Z'), to: new Date(), tz: TIME_ZONE, bucket: 'week' })}`),
    api('/fuel-logs?limit=500'),
  ]);
  const title = h('h1', {}, 'Consumi');
  if (!series.length) return [h('div', { class: 'page-header' }, title), empty('Nessun viaggio registrato.')];

  const { calibration_factor: factor, real_liters_per_100km: real, trip_liters_per_100km: estimated } = consumption;
  const priced = fuelLogs.filter((log) => log.price_eur_l).sort((a, b) => new Date(a.filled_at) - new Date(b.filled_at));
  const thisWeek = currentWeek();
  const weeks = series.map((point) => {
    const liters = point.fuel_l === null ? null : point.fuel_l * (factor ?? 1);
    const rate = point.liters_per_100km === null ? null : point.liters_per_100km * (factor ?? 1);
    const price = priceFor(point.period, priced);
    return { ...point, liters, rate, cost: liters !== null && price ? liters * price : null };
  });

  const start = range.days && shiftDay(dayKey(Date.now()), -range.days);
  const shown = weeks.filter((week) => !start || week.period >= start);
  const stretches = consumption.stretches.filter((item) => !start || dayKey(item.end) >= start);

  const current = weeks.find((week) => week.period === thisWeek);
  const last = weeks.find((week) => week.period === shiftDay(thisWeek, -7));
  const before = weeks.find((week) => week.period === shiftDay(thisWeek, -14));
  const weekNote = (week) => (week ? `${num(week.distance_km)} km · ${week.cost === null ? 'costo n/d' : euro(week.cost)}` : 'Nessun viaggio');
  const change = last?.rate && before?.rate ? (last.rate / before.rate - 1) * 100 : null;
  const latestPrice = priced.at(-1)?.price_eur_l;
  const bestRate = real ?? estimated;

  const kpis = tiles(
    tile('Consumo reale', num(real, 1), 'l/100 km', real ? 'Dai litri messi tra un pieno e l’altro' : 'Servono due pieni con i litri'),
    tile('Consumo stimato', num(estimated, 1), 'l/100 km', 'Dai viaggi, negli stessi tratti'),
    tile('Scarto della stima', factor ? signed((1 / factor - 1) * 100) : 'n/d', factor ? '%' : '', factor ? 'Rispetto ai litri messi' : ''),
    tile('Costo per 100 km', bestRate && latestPrice ? euro(bestRate * latestPrice) : 'n/d', '', latestPrice ? `Con l’ultimo prezzo, ${num(latestPrice, 3)} €/l` : 'Manca il prezzo al litro'),
    tile('Questa settimana', num(current?.liters ?? null, 1), 'l', weekNote(current)),
    tile('Settimana scorsa', num(last?.liters ?? null, 1), 'l', `${weekNote(last)}${change === null ? '' : ` · l/100 km ${signed(change)}% sulla precedente`}`),
  );

  const weekChart = h('div', { class: 'chart', 'data-label': 'Consumo per settimana in litri ogni 100 km' });
  const weekName = (week) => `${periodLabel(week.period, 'week', true)}${week.period === thisWeek ? ' (in corso)' : ''}`;
  const weekItems = shown.map((week) => ({
    label: periodLabel(week.period, 'week'),
    value: week.rate,
    title: weekName(week),
    rows: [
      ['Consumo', `${num(week.rate, 1)} l/100 km`],
      ['Distanza', `${num(week.distance_km)} km`],
      ['Carburante', `${num(week.liters, 1)} l`],
      ['Costo', euro(week.cost)],
      ['Velocità media', `${num(week.average_kmh)} km/h`],
    ],
  }));
  const weekTable = dataTable(
    [
      { label: 'Settimana' },
      { label: 'Km', numeric: true },
      { label: 'Litri', numeric: true },
      { label: 'l/100 km', numeric: true },
      { label: 'Costo', numeric: true },
      { label: 'Velocità media', numeric: true },
    ],
    [...shown].reverse().map((week) => ({
      cells: [weekName(week), num(week.distance_km), num(week.liters, 1), num(week.rate, 1), euro(week.cost), `${num(week.average_kmh)} km/h`],
    })),
  );

  const usable = stretches.filter((item) => !item.issue);
  const stretchName = (item) => `${date(item.start)} – ${date(item.end)}`;
  const gap = (item) => (item.issue ? null : (item.estimated_l / item.liters - 1) * 100);
  const stretchChart = h('div', { class: 'chart', 'data-label': 'Litri messi e litri stimati tra un pieno e l’altro' });
  const stretchTable = dataTable(
    [
      { label: 'Da un pieno all’altro' },
      { label: 'Km', numeric: true },
      { label: 'Litri messi', numeric: true },
      { label: 'Litri stimati', numeric: true },
      { label: 'Scarto', numeric: true },
      { label: 'Reale l/100 km', numeric: true },
      { label: 'Spesa', numeric: true },
    ],
    [...stretches].reverse().map((item) => ({
      cells: [
        stretchName(item),
        num(item.distance_km),
        num(item.liters, 1),
        num(item.estimated_l, 1),
        item.issue ? h('span', { class: 'muted' }, ISSUES[item.issue]) : `${signed(gap(item))}%`,
        item.issue ? '—' : num(per100(item.liters, item.distance_km), 1),
        euro(item.total_eur),
      ],
    })),
  );

  setTimeout(() => {
    if (weekItems.some((item) => item.value)) barChart(weekChart, { items: weekItems, format: (value) => num(value, 1) });
    if (usable.length) {
      barChart(stretchChart, {
        items: usable.map((item) => ({
          label: shortDate(item.end),
          values: [item.liters, item.estimated_l],
          title: stretchName(item),
          rows: [
            ['Messi', `${num(item.liters, 1)} l`],
            ['Stimati', `${num(item.estimated_l, 1)} l`],
            ['Scarto', `${signed(gap(item))}%`],
          ],
        })),
        format: (value) => `${num(value)} l`,
      });
    }
  });

  const filter = h(
    'div',
    { class: 'filters', role: 'group', 'aria-label': 'Periodo dei grafici' },
    RANGES.map((item) =>
      h('a', { class: `chip${item === range ? ' selected' : ''}`, href: `#/consumi?periodo=${item.id}`, 'aria-current': item === range ? 'true' : null }, item.label),
    ),
  );
  return [
    h('div', { class: 'page-header' }, title, filter),
    kpis,
    h(
      'div',
      { class: 'grid' },
      card('Consumo per settimana', {
        wide: true,
        subtitle: factor
          ? 'Litri ogni 100 km: stima dei viaggi corretta con i litri messi davvero'
          : 'Litri ogni 100 km: stima dei viaggi, non ancora corretta con i rifornimenti',
        body: shown.some((week) => week.rate) ? weekChart : empty('Nessun dato sul consumo in questo periodo.'),
      }),
      card('Settimana per settimana', { wide: true, subtitle: 'Il costo usa il prezzo dell’ultimo rifornimento fatto entro la settimana', body: weekTable }),
      card('Litri messi e litri stimati', {
        wide: true,
        subtitle: 'Tra un pieno e il successivo. Conta solo se hai segnato come pieno i rifornimenti che lo erano davvero',
        body: stretches.length
          ? [usable.length ? [seriesLegend('Messi', 'Stimati'), stretchChart] : null, stretchTable]
          : empty('Servono almeno due rifornimenti segnati come pieno.'),
      }),
    ),
  ];
}

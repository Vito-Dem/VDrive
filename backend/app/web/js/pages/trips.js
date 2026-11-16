import { api, query } from '../api.js';
import { h } from '../dom.js';
import { date, duration, num, time } from '../format.js';
import { dataTable, empty } from '../ui.js';

const PAGE_SIZE = 50;
const COLUMNS = [
  { label: 'Data' },
  { label: 'Partenza' },
  { label: 'Durata', numeric: true },
  { label: 'Distanza', numeric: true },
  { label: 'Media', numeric: true },
  { label: 'Massima', numeric: true },
  { label: 'Al minimo', numeric: true },
  { label: 'Carburante', numeric: true },
];

function tripRow(trip) {
  const stats = trip.stats;
  return {
    id: trip.id,
    cells: [
      date(trip.started_at),
      time(trip.started_at),
      stats ? duration(stats.duration_s) : 'In corso',
      stats ? `${num(stats.distance_km, 1)} km` : '—',
      stats ? `${num(stats.average_kmh)} km/h` : '—',
      stats ? `${num(stats.max_kmh)} km/h` : '—',
      stats ? `${num(stats.idle_pct)}%` : '—',
      stats?.fuel_l != null ? `${num(stats.fuel_l, 2)} l${stats.fuel_estimated ? '*' : ''}` : '—',
    ],
  };
}

export async function tripsPage() {
  const first = await api(`/trips${query({ limit: PAGE_SIZE })}`);
  const header = h('div', { class: 'page-header' }, h('h1', {}, 'Viaggi'));
  if (!first.length) return [header, empty('Nessun viaggio sincronizzato. I viaggi arrivano qui quando il telefono si collega al server.')];

  const open = (row) => (location.hash = `#/viaggi/${row.id}`);
  const container = h('section', { class: 'card wide' });
  const more = h('button', { class: 'ghost', type: 'button' }, 'Carica altri');
  let trips = first;

  const render = () => {
    container.replaceChildren(dataTable(COLUMNS, trips.map(tripRow), { onRowClick: open }));
    if (trips.some((trip) => trip.stats?.fuel_estimated)) container.append(h('p', { class: 'footnote' }, '* Carburante stimato dal flusso d’aria.'));
    if (trips.length % PAGE_SIZE === 0) container.append(more);
  };
  more.addEventListener('click', async () => {
    more.disabled = true;
    const next = await api(`/trips${query({ limit: PAGE_SIZE, before: trips.at(-1).started_at })}`);
    trips = trips.concat(next);
    more.disabled = false;
    render();
    if (!next.length) more.remove();
  });
  render();
  return [header, container];
}

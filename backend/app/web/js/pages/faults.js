import { api } from '../api.js';
import { h } from '../dom.js';
import { date, time } from '../format.js';
import { card, dataTable, faultDescription, stateBadge } from '../ui.js';

export async function faultsPage() {
  const events = await api('/dtc-events?limit=500');
  const header = h(
    'div',
    { class: 'page-header' },
    h('div', {}, h('h1', {}, 'Errori centralina'), h('p', { class: 'muted' }, 'Solo lettura: VDrive non cancella mai gli errori dalla centralina.')),
  );
  if (!events.length) return [header, h('div', { class: 'ok-state large' }, h('span', { 'aria-hidden': 'true' }, '✓'), ' Nessun errore rilevato finora')];

  // Gli eventi arrivano dal più recente: il primo di ogni codice è l'ultimo stato visto.
  const byCode = new Map();
  for (const event of events) {
    const entry = byCode.get(event.code) ?? { code: event.code, last: event, first: event, count: 0, trips: new Set() };
    entry.first = event;
    entry.count += 1;
    if (event.trip_id) entry.trips.add(event.trip_id);
    byCode.set(event.code, entry);
  }

  const summary = dataTable(
    [{ label: 'Codice' }, { label: 'Descrizione' }, { label: 'Ultimo stato' }, { label: 'Prima volta' }, { label: 'Ultima volta' }, { label: 'Rilevazioni', numeric: true }],
    [...byCode.values()].map((entry) => ({
      cells: [h('strong', { class: 'code' }, entry.code), faultDescription(entry.code), stateBadge(entry.last.state), date(entry.first.observed_at), date(entry.last.observed_at), entry.count],
    })),
  );
  const history = dataTable(
    [{ label: 'Data' }, { label: 'Ora' }, { label: 'Codice' }, { label: 'Stato' }, { label: 'Viaggio' }],
    events.map((event) => ({
      cells: [
        date(event.observed_at),
        time(event.observed_at),
        h('strong', { class: 'code' }, event.code),
        stateBadge(event.state),
        event.trip_id ? h('a', { href: `#/viaggi/${event.trip_id}` }, 'Apri') : '—',
      ],
    })),
  );

  return [
    header,
    h(
      'div',
      { class: 'grid' },
      card('Codici rilevati', { wide: true, subtitle: 'Un codice indica il sintomo o il circuito coinvolto, non il pezzo da sostituire.', body: summary }),
      card('Cronologia', { wide: true, body: history }),
    ),
  ];
}

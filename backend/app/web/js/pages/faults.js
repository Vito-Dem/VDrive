import { api } from '../api.js';
import { h } from '../dom.js';
import { date, time } from '../format.js';
import { card, dataTable, empty, faultDescription, stateBadge } from '../ui.js';

const hex = (value) => value.toString(16).toUpperCase().padStart(2, '0');

// Stessa lettura dello stato dell'app: bit UDS (ISO 14229) o stato KWP2000 (ISO 14230).
function statusLabels(protocol, status) {
  const labels = [];
  if (protocol === 'KWP') {
    labels.push(['', 'memorizzato', 'presente', 'presente ora'][(status >> 5) & 3]);
  } else {
    if (status & 0x01) labels.push('presente ora');
    if (status & 0x04) labels.push('in sospeso');
    if (status & 0x08) labels.push('memorizzato');
  }
  if (status & 0x80) labels.push('spia accesa');
  return labels.filter(Boolean).join(', ');
}

function fullCode(fault) {
  return fault.failure_type == null ? fault.code : `${fault.code}-${hex(fault.failure_type)}`;
}

function scanCard(scan) {
  if (!scan) {
    return card('Centraline', {
      wide: true,
      body: empty('Nessuna scansione. Dall’app: Diagnosi → Avvia scansione, con il quadro acceso.'),
    });
  }
  const faultsTotal = scan.ecus.reduce((sum, ecu) => sum + ecu.faults.length, 0);
  const rows = scan.ecus.map((ecu) => ({
    cells: [
      h('strong', {}, ecu.name, ecu.bus === 'body' ? h('span', { class: 'muted' }, ' · CAN lento') : null),
      h('span', { class: 'code' }, hex(ecu.address)),
      ecu.protocol ?? '—',
      ecu.part_number ?? '—',
      ecu.error
        ? h('span', { class: 'badge warning' }, h('span', { 'aria-hidden': 'true' }, '●'), ' Non letta')
        : ecu.faults.length
          ? h('span', { class: 'badge critical' }, h('span', { 'aria-hidden': 'true' }, '■'), ecu.faults.length === 1 ? ' 1 errore' : ` ${ecu.faults.length} errori`)
          : h('span', { class: 'ok-inline' }, h('span', { 'aria-hidden': 'true' }, '✓'), ' Nessuno'),
    ],
  }));
  const details = scan.ecus
    .filter((ecu) => ecu.faults.length)
    .map((ecu) =>
      h(
        'div',
        { class: 'ecu-faults' },
        h('h3', {}, `${ecu.name} (${hex(ecu.address)})`),
        h(
          'ul',
          { class: 'fault-list' },
          ecu.faults.map((fault) =>
            h('li', {}, h('strong', { class: 'code' }, fullCode(fault)), ` ${faultDescription(fault.code)}`, h('span', { class: 'muted' }, statusLabels(ecu.protocol, fault.status))),
          ),
        ),
      ),
    );
  return card('Centraline', {
    wide: true,
    subtitle: `Ultima scansione il ${date(scan.started_at)} alle ${time(scan.started_at)}: ${scan.ecus.length} centraline, ${faultsTotal} errori. I nomi sono indicativi.`,
    body: [dataTable([{ label: 'Centralina' }, { label: 'Indirizzo' }, { label: 'Protocollo' }, { label: 'Ricambio' }, { label: 'Errori' }], rows), details],
  });
}

function clearsCard(clears) {
  if (!clears.length) return null;
  return card('Cancellazioni', {
    wide: true,
    subtitle: 'Fatte dall’app in auto, a motore spento e con doppia conferma. Il sito non può cancellare.',
    body: dataTable(
      [{ label: 'Data' }, { label: 'Centralina' }, { label: 'Esito' }, { label: 'Errori prima' }, { label: 'Dopo' }],
      clears.map((event) => ({
        cells: [
          `${date(event.at)} ${time(event.at)}`,
          event.ecu_name,
          h('span', { class: event.success ? 'ok-inline' : 'badge critical' }, event.success ? '✓ ' : '', event.message),
          event.before.map(fullCode).join(', ') || '—',
          event.after == null ? 'n/d' : event.after.map(fullCode).join(', ') || 'nessuno',
        ],
      })),
    ),
  });
}

export async function faultsPage() {
  const [events, scans, clears] = await Promise.all([
    api('/dtc-events?limit=500'),
    api('/diagnostics/scans?limit=1'),
    api('/diagnostics/clears?limit=100'),
  ]);
  const header = h(
    'div',
    { class: 'page-header' },
    h('div', {}, h('h1', {}, 'Errori centralina'), h('p', { class: 'muted' }, 'Il sito mostra soltanto: scansioni e cancellazioni si fanno dall’app, collegata all’auto.')),
  );

  // Gli eventi arrivano dal più recente: il primo di ogni codice è l'ultimo stato visto.
  const byCode = new Map();
  for (const event of events) {
    const entry = byCode.get(event.code) ?? { code: event.code, last: event, first: event, count: 0, trips: new Set() };
    entry.first = event;
    entry.count += 1;
    if (event.trip_id) entry.trips.add(event.trip_id);
    byCode.set(event.code, entry);
  }

  const tripCards = events.length
    ? [
        card('Errori del motore nei viaggi', {
          wide: true,
          subtitle: 'Letti a ogni viaggio. Un codice indica il sintomo o il circuito coinvolto, non il pezzo da sostituire.',
          body: dataTable(
            [{ label: 'Codice' }, { label: 'Descrizione' }, { label: 'Ultimo stato' }, { label: 'Prima volta' }, { label: 'Ultima volta' }, { label: 'Rilevazioni', numeric: true }],
            [...byCode.values()].map((entry) => ({
              cells: [h('strong', { class: 'code' }, entry.code), faultDescription(entry.code), stateBadge(entry.last.state), date(entry.first.observed_at), date(entry.last.observed_at), entry.count],
            })),
          ),
        }),
        card('Cronologia', {
          wide: true,
          body: dataTable(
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
          ),
        }),
      ]
    : [h('div', { class: 'ok-state large wide-row' }, h('span', { 'aria-hidden': 'true' }, '✓'), ' Nessun errore del motore nei viaggi')];

  return [header, h('div', { class: 'grid' }, scanCard(scans[0]), clearsCard(clears), tripCards)];
}

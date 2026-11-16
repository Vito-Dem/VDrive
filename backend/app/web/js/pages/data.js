import { api, query } from '../api.js';
import { clear, h } from '../dom.js';
import { date, num, time } from '../format.js';
import { card, empty, tile, tiles } from '../ui.js';

const PAGE = 300;
const SERVICES = {
  1: 'OBD 01 · dati attuali',
  2: 'OBD 02 · freeze frame',
  6: 'OBD 06 · test di bordo',
  9: 'OBD 09 · informazioni',
  0x1a: 'KWP 1A · identificazione',
  0x21: 'KWP 21 · dati locali',
  0x22: 'UDS 22 · identificativi',
};
// Stessi nomi indicativi dell'app: solo il motore (10) è documentato per le FCA.
const ECU_NAMES = { 0x10: 'Motore', 0x18: 'Cambio', 0x28: 'ABS / ESC', 0x30: 'Servosterzo', 0x40: 'Body computer', 0x58: 'Airbag', 0x60: 'Quadro strumenti' };

const hex = (value, digits = 2) => value.toString(16).toUpperCase().padStart(digits, '0');
const ecuLabel = (address) => `${ECU_NAMES[address] ?? 'Centralina'} (${hex(address)})`;
const identifier = (entry) => hex(entry.identifier, entry.service === 0x22 ? 4 : 2);
const key = (entry) => `${entry.ecu_address}-${entry.service}-${entry.identifier}`;
const value = (entry) => entry?.decoded ?? entry?.raw ?? '';

function explorationLabel(exploration) {
  const target = exploration.ecu_address == null ? '' : ` · ${ecuLabel(exploration.ecu_address)}`;
  const state = exploration.finished_at ? '' : exploration.next_identifier != null ? ` · ferma a ${hex(exploration.next_identifier, 4)}` : ' · incompleta';
  return `${date(exploration.started_at)} ${time(exploration.started_at)} · ${exploration.kind}${target} · ${num(exploration.entries)} dati${state}`;
}

function toCsv(rows, compare) {
  const cell = (text) => `"${String(text ?? '').replaceAll('"', '""')}"`;
  const header = ['centralina', 'servizio', 'identificativo', 'nome', 'valore', 'grezzo', ...(compare ? ['valore confronto', 'grezzo confronto'] : [])];
  const lines = rows.map(({ entry, other }) =>
    [hex(entry.ecu_address), hex(entry.service), identifier(entry), entry.name, entry.decoded, entry.raw, ...(compare ? [other?.decoded, other?.raw] : [])].map(cell).join(';'),
  );
  return [header.map(cell).join(';'), ...lines].join('\r\n');
}

function download(name, text) {
  const link = h('a', { href: URL.createObjectURL(new Blob(['﻿', text], { type: 'text/csv;charset=utf-8' })), download: name });
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}

export async function dataPage(params) {
  const explorations = await api('/diagnostics/explorations?limit=100');
  const header = h(
    'div',
    { class: 'page-header' },
    h('div', {}, h('h1', {}, 'Dati OBD'), h('p', { class: 'muted' }, 'Tutto ciò che le centraline della Giulietta hanno risposto alle esplorazioni dell’app. Solo lettura.')),
  );
  if (!explorations.length) {
    return [header, empty('Nessuna esplorazione. Dall’app: Diagnosi → Esplora tutti i dati raggiungibili, con il quadro acceso.')];
  }

  const selected = explorations.find((item) => item.id === params.get('id')) ?? explorations[0];
  const compared = explorations.find((item) => item.id === params.get('confronta') && item.id !== selected.id);
  const [entries, otherEntries] = await Promise.all([
    api(`/diagnostics/explorations/${selected.id}/entries`),
    compared ? api(`/diagnostics/explorations/${compared.id}/entries`) : Promise.resolve([]),
  ]);
  const others = new Map(otherEntries.map((entry) => [key(entry), entry]));

  const go = (id, compare) => {
    location.hash = `#/dati${query({ id, confronta: compare || undefined })}`;
  };
  const pick = (current, onChange, withNone) =>
    h(
      'select',
      { class: 'select', onchange: (event) => onChange(event.target.value) },
      withNone ? h('option', { value: '' }, 'Nessun confronto') : null,
      explorations.map((item) => h('option', { value: item.id, selected: item.id === current?.id }, explorationLabel(item))),
    );

  const outOfLimits = entries.filter((entry) => (entry.decoded ?? '').includes('FUORI LIMITE'));
  const ecus = [...new Set(entries.map((entry) => entry.ecu_address))].sort((a, b) => a - b);
  const services = [...new Set(entries.map((entry) => entry.service))].sort((a, b) => a - b);
  const changedCount = compared ? entries.filter((entry) => others.has(key(entry)) && others.get(key(entry)).raw !== entry.raw).length : 0;

  // Filtri locali: cambiano la tabella senza ricaricare i dati.
  const state = { ecu: null, service: null, text: '', changedOnly: false, shown: PAGE };
  const tableBox = h('div');
  const counter = h('span', { class: 'muted' });

  const chipGroup = (label, items, current, describe, onPick) =>
    h(
      'div',
      { class: 'filters', role: 'group', 'aria-label': label },
      [null, ...items].map((item) =>
        h(
          'button',
          {
            type: 'button',
            class: `chip${current() === item ? ' selected' : ''}`,
            onclick: (event) => {
              onPick(item);
              event.currentTarget.parentElement.querySelectorAll('.chip').forEach((chip) => chip.classList.remove('selected'));
              event.currentTarget.classList.add('selected');
            },
          },
          item == null ? 'Tutte' : describe(item),
        ),
      ),
    );

  function visibleRows() {
    const text = state.text.trim().toLowerCase();
    return entries
      .map((entry) => ({ entry, other: others.get(key(entry)) }))
      .filter(({ entry, other }) => {
        if (state.ecu != null && entry.ecu_address !== state.ecu) return false;
        if (state.service != null && entry.service !== state.service) return false;
        if (state.changedOnly && (!other || other.raw === entry.raw)) return false;
        if (!text) return true;
        return [entry.name, identifier(entry), entry.decoded, entry.raw, hex(entry.ecu_address)].some((field) => (field ?? '').toLowerCase().includes(text));
      });
  }

  function renderTable() {
    const rows = visibleRows();
    counter.textContent = `${num(rows.length)} dati`;
    const headers = ['Centralina', 'Servizio', 'Id', 'Nome', 'Valore', 'Grezzo', ...(compared ? ['Confronto'] : [])];
    const body = rows.slice(0, state.shown).map(({ entry, other }) => {
      const changed = compared && other && other.raw !== entry.raw;
      const missing = compared && !other;
      return h(
        'tr',
        { class: changed ? 'changed' : '' },
        h('td', {}, ecuLabel(entry.ecu_address)),
        h('td', { class: 'muted' }, hex(entry.service)),
        h('td', { class: 'code' }, identifier(entry)),
        h('td', {}, entry.name),
        h('td', { class: (entry.decoded ?? '').includes('FUORI LIMITE') ? 'warning-text' : '' }, entry.decoded ?? '—'),
        h('td', { class: 'code raw' }, entry.raw || '(vuoto)'),
        compared ? h('td', { class: 'code raw' }, missing ? 'assente' : changed ? value(other) : 'uguale') : null,
      );
    });
    clear(tableBox).append(
      rows.length
        ? h('div', { class: 'table-wrap' }, h('table', { class: 'data-table' }, h('thead', {}, h('tr', {}, headers.map((label) => h('th', {}, label)))), h('tbody', {}, body)))
        : empty('Nessun dato con questi filtri.'),
    );
    if (rows.length > state.shown) {
      tableBox.append(
        h('button', { type: 'button', class: 'ghost', onclick: () => { state.shown += PAGE; renderTable(); } }, `Mostra altri (${num(rows.length - state.shown)})`),
      );
    }
  }

  const search = h('input', { class: 'search', type: 'search', placeholder: 'Cerca nome, identificativo o valore', 'aria-label': 'Cerca' });
  search.addEventListener('input', () => {
    state.text = search.value;
    state.shown = PAGE;
    renderTable();
  });
  const changedToggle = compared
    ? h(
        'label',
        { class: 'toggle' },
        h('input', { type: 'checkbox', onchange: (event) => { state.changedOnly = event.target.checked; state.shown = PAGE; renderTable(); } }),
        ` Solo i valori cambiati (${num(changedCount)})`,
      )
    : null;
  const exportButton = h(
    'button',
    { type: 'button', class: 'ghost small', onclick: () => download(`vdrive-dati-${selected.started_at.slice(0, 10)}.csv`, toCsv(visibleRows(), Boolean(compared))) },
    'Scarica CSV',
  );

  setTimeout(renderTable);

  return [
    header,
    h(
      'section',
      { class: 'card wide pickers' },
      h('label', {}, h('span', {}, 'Esplorazione'), pick(selected, (id) => go(id, compared?.id))),
      h('label', {}, h('span', {}, 'Confronta con'), pick(compared, (id) => go(selected.id, id), true)),
      h(
        'p',
        { class: 'muted small' },
        'Il confronto serve a capire i dati Alfa: per esempio un’esplorazione prima e una dopo una rigenerazione del filtro antiparticolato mostrano quali identificativi cambiano.',
      ),
    ),
    tiles(
      tile('Dati letti', num(entries.length)),
      tile('Centraline', num(ecus.length)),
      tile('PID OBD', num(entries.filter((entry) => entry.service === 1).length), '', 'dati attuali'),
      tile('Identificativi UDS', num(entries.filter((entry) => entry.service === 0x22).length)),
      tile('Test fuori limite', num(outOfLimits.length), '', outOfLimits.length ? 'da guardare' : 'nessuno'),
      compared ? tile('Valori cambiati', num(changedCount), '', 'rispetto al confronto') : null,
    ),
    outOfLimits.length
      ? card('Test di bordo fuori limite', {
          wide: true,
          subtitle: 'Risultati che la centralina stessa considera fuori dai limiti: sono i primi da guardare.',
          body: h(
            'ul',
            { class: 'fault-list' },
            outOfLimits.map((entry) => h('li', {}, h('strong', {}, `${entry.name}`), h('span', { class: 'muted' }, ecuLabel(entry.ecu_address)), h('span', { class: 'warning-text' }, entry.decoded))),
          ),
        })
      : null,
    h(
      'section',
      { class: 'card wide' },
      h('div', { class: 'card-header' }, h('div', {}, h('h2', {}, 'Tutti i dati'), counter), exportButton),
      h(
        'div',
        { class: 'data-filters' },
        chipGroup('Centralina', ecus, () => state.ecu, ecuLabel, (item) => { state.ecu = item; state.shown = PAGE; renderTable(); }),
        chipGroup('Servizio', services, () => state.service, (item) => SERVICES[item] ?? hex(item), (item) => { state.service = item; state.shown = PAGE; renderTable(); }),
        h('div', { class: 'search-row' }, search, changedToggle),
      ),
      tableBox,
    ),
  ];
}

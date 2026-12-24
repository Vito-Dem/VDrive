import { AuthError } from './api.js';
import { h } from './dom.js';

export function tile(label, value, unit = '', note = '') {
  return h(
    'div',
    { class: 'tile' },
    h('span', { class: 'tile-label' }, label),
    h('span', { class: 'tile-value' }, value, unit ? h('span', { class: 'tile-unit' }, ` ${unit}`) : null),
    note ? h('span', { class: 'tile-note' }, note) : null,
  );
}

export function tiles(...items) {
  return h('div', { class: 'tiles' }, items);
}

// Card con grafico e, se servono, i dati in tabella: l'informazione non resta affidata al solo colore.
export function card(title, { subtitle, body, table, wide, extra } = {}) {
  const content = h('div', { class: 'card-body' }, body);
  const header = h('div', { class: 'card-header' }, h('div', {}, h('h2', {}, title), subtitle ? h('p', { class: 'card-subtitle' }, subtitle) : null), extra);
  let tableView = null;
  if (table) {
    tableView = h('div', { class: 'card-table', hidden: true }, dataTable(table.columns, table.rows));
    const toggle = h('button', { class: 'ghost small', type: 'button', 'aria-expanded': 'false' }, 'Tabella');
    toggle.addEventListener('click', () => {
      const open = tableView.hidden;
      tableView.hidden = !open;
      content.hidden = open;
      toggle.setAttribute('aria-expanded', String(open));
      toggle.textContent = open ? 'Grafico' : 'Tabella';
    });
    header.append(toggle);
  }
  return h('section', { class: `card${wide ? ' wide' : ''}` }, header, content, tableView);
}

export function dataTable(columns, rows, { onRowClick } = {}) {
  return h(
    'div',
    { class: 'table-wrap' },
    h(
      'table',
      {},
      h('thead', {}, h('tr', {}, columns.map((column) => h('th', { class: column.numeric ? 'num' : '' }, column.label)))),
      h(
        'tbody',
        {},
        rows.map((row) => {
          const tr = h('tr', { class: onRowClick ? 'clickable' : '' }, columns.map((column, index) => h('td', { class: column.numeric ? 'num' : '' }, row.cells[index])));
          if (onRowClick) {
            tr.tabIndex = 0;
            tr.addEventListener('click', () => onRowClick(row));
            tr.addEventListener('keydown', (event) => event.key === 'Enter' && onRowClick(row));
          }
          return tr;
        }),
      ),
    ),
  );
}

// Stessi limiti del server.
export const PASSWORD_RULES = { minlength: 10, maxlength: 128 };
export const EMAIL_RULES = { type: 'email', maxlength: 254 };

let fieldCount = 0;

// Etichetta e campo: `input` serve a leggere il valore.
export function field(label, attrs = {}) {
  const id = `field-${++fieldCount}`;
  const input = h('input', { id, type: 'text', ...attrs });
  return { input, nodes: [h('label', { for: id }, label), input] };
}

// Card con un modulo. `action` invia i dati e restituisce il messaggio di conferma.
export function formCard(title, { subtitle, fields, submit, action }) {
  const feedback = h('p', { class: 'form-feedback', role: 'status' });
  const button = h('button', { type: 'submit', class: 'primary' }, submit);
  const form = h('form', { class: 'form' }, fields.map((item) => item.nodes ?? item), feedback, button);
  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    button.disabled = true;
    feedback.textContent = '';
    try {
      feedback.textContent = await action();
      feedback.classList.remove('error');
    } catch (error) {
      feedback.textContent = error instanceof AuthError ? 'La sessione è scaduta: ricarica la pagina.' : error.message;
      feedback.classList.add('error');
    } finally {
      button.disabled = false;
    }
  });
  return card(title, { subtitle, body: form });
}

export function empty(message) {
  return h('div', { class: 'empty' }, message);
}

export function loading() {
  return h('div', { class: 'loading', role: 'status' }, 'Caricamento…');
}

export function errorBox(error) {
  return h('div', { class: 'error-box', role: 'alert' }, error.message || String(error));
}

const STATES = {
  permanent: { label: 'Permanente', className: 'critical', icon: '■' },
  stored: { label: 'Memorizzato', className: 'serious', icon: '▲' },
  pending: { label: 'In sospeso', className: 'warning', icon: '●' },
};

export function stateBadge(state) {
  const info = STATES[state] ?? { label: state, className: '', icon: '' };
  return h('span', { class: `badge ${info.className}` }, h('span', { 'aria-hidden': 'true' }, info.icon), ` ${info.label}`);
}

// Stesse descrizioni dell'app Android, più una spiegazione generica per famiglia.
const FAULTS = {
  P0087: 'Pressione carburante troppo bassa',
  P0101: 'Segnale del debimetro fuori range',
  P0234: 'Sovralimentazione eccessiva',
  P0299: 'Sovralimentazione insufficiente',
  P0380: 'Circuito candelette',
  P0401: 'Flusso EGR insufficiente',
  P0402: 'Flusso EGR eccessivo',
  P0670: 'Modulo candelette',
  P2002: 'Efficienza del filtro antiparticolato bassa',
  P242F: 'Accumulo di cenere nel filtro antiparticolato',
};
const FAMILIES = { P: 'Motore e trasmissione', C: 'Telaio', B: 'Carrozzeria', U: 'Rete di comunicazione' };

export function faultDescription(code) {
  return FAULTS[code] ?? `${FAMILIES[code[0]] ?? 'Errore'}: descrizione non disponibile`;
}

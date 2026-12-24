import { api } from '../api.js';
import { barChart } from '../charts.js';
import { h } from '../dom.js';
import { date, euro, fromLocalInput, num, time, toLocalInput } from '../format.js';
import { card, dataTable, empty, errorBox, field, formCard, tile, tiles } from '../ui.js';

const number = (input) => (input.value === '' ? null : Number(input.value));
const incomplete = (log) => log.liters === null || log.total_eur === null;

// Litri, prezzo e spesa: con due valori il terzo si calcola, e si ricalcola se uno cambia.
function amountFields(log) {
  const amount = (label, value, max, min) => field(label, { type: 'number', inputmode: 'decimal', step: 'any', min, max, value });
  const liters = amount('Litri', log?.liters, 200, 0.01);
  const price = amount('Prezzo al litro (€)', log?.price_eur_l, 10, 0.001);
  const total = amount('Spesa totale (€)', log?.total_eur, 1000, 0);
  // Dal valore toccato meno di recente, che è quello da ricalcolare, al più recente.
  let order = [price, liters, total];

  function complete(changed) {
    const others = order.filter((item) => item !== changed);
    if (changed.input.value === '') {
      order = [changed, ...others];
      return;
    }
    order = [...others, changed];
    const [target, ...sources] = order;
    if (sources.some((item) => !(number(item.input) > 0))) return;
    const [l, p, t] = [liters, price, total].map((item) => number(item.input));
    // Lo scontrino può differire di qualche centesimo: in quel caso resta quello che è scritto.
    if (l && p && t && Math.abs(l * p - t) <= 0.02 + l * 0.0005) return;
    if (target === total) total.input.value = (l * p).toFixed(2);
    else if (target === price) price.input.value = (t / l).toFixed(3);
    else liters.input.value = (t / p).toFixed(2);
  }

  for (const item of order) item.input.addEventListener('change', () => complete(item));
  return { liters, price, total };
}

// Rifornimento già salvato a cui si riferisce la ricevuta: vicino nel tempo e con importi compatibili.
// Così si completa quello segnato dal telefono e la stessa ricevuta non crea doppioni.
function findLog(logs, receipt) {
  const distance = (log) => Math.abs(new Date(log.filled_at) - new Date(receipt.filled_at));
  const compatible = (log, key, tolerance) => log[key] === null || Math.abs(log[key] - receipt[key]) <= tolerance;
  return logs
    .filter((log) => distance(log) <= 2 * 3_600_000 && compatible(log, 'liters', 0.1) && compatible(log, 'total_eur', 0.05))
    .sort((a, b) => distance(a) - distance(b))[0] ?? null;
}

// Modulo per un rifornimento nuovo, oppure per completare o correggere `log`.
// Con `receipt` data e importi arrivano dalla ricevuta, il resto da `log`.
function fuelForm(log, reload, close, receipt) {
  const values = log || receipt ? { ...log, ...receipt } : null;
  const initialTime = toLocalInput(values?.filled_at ?? Date.now());
  const when = field('Data e ora', { type: 'datetime-local', required: true, value: initialTime });
  const { liters, price, total } = amountFields(values);
  const odometer = field('Chilometri totali', { type: 'number', inputmode: 'numeric', step: 1, min: 0, max: 2000000, value: log?.odometer_km });
  const fullTank = h('input', { type: 'checkbox', id: 'fuel-full', checked: log?.full_tank ?? true });
  const id = log?.id ?? crypto.randomUUID();

  const cancel = h('button', { class: 'ghost small', type: 'button', onclick: close }, 'Annulla');
  const remove = log && h('button', { class: 'ghost small', type: 'button' }, 'Elimina');
  remove?.addEventListener('click', async () => {
    if (!confirm(`Eliminare il rifornimento del ${date(log.filled_at)}?`)) return;
    remove.disabled = true;
    try {
      await api(`/fuel-logs/${id}`, { method: 'DELETE' });
      reload();
    } catch (error) {
      remove.disabled = false;
      alert(error.message);
    }
  });

  let subtitle = 'Serve solo la data. Tra litri, prezzo e spesa bastano due valori: il terzo si calcola da solo.';
  if (receipt) {
    subtitle = log
      ? 'Questo rifornimento c’è già: ho inserito i dati della ricevuta. Controlla e salva per aggiornarlo.'
      : 'Dati letti dalla ricevuta. Indica se hai fatto il pieno e, se vuoi, i chilometri, poi salva.';
  }
  const form = formCard(log ? 'Modifica rifornimento' : 'Nuovo rifornimento', {
    subtitle,
    fields: [when, h('label', { class: 'check', for: 'fuel-full' }, fullTank, ' Ho fatto il pieno'), liters, price, total, odometer],
    submit: 'Salva',
    async action() {
      // Se l'ora non cambia restano anche i secondi registrati dal telefono o dalla ricevuta.
      const filledAt = values && when.input.value === initialTime ? new Date(values.filled_at) : fromLocalInput(when.input.value);
      if (filledAt > new Date()) throw new Error('La data è nel futuro.');
      const body = {
        filled_at: filledAt.toISOString(),
        liters: number(liters.input),
        price_eur_l: number(price.input),
        total_eur: number(total.input),
        odometer_km: number(odometer.input),
        full_tank: fullTank.checked,
      };
      if (log) await api(`/fuel-logs/${id}`, { method: 'PUT', body });
      else await api('/fuel-logs', { method: 'POST', body: { id, ...body } });
      reload();
      return 'Rifornimento salvato.';
    },
  });
  form.classList.add('wide');
  form.querySelector('.card-header').append(h('div', { class: 'topbar-actions' }, remove, cancel));
  return form;
}

export async function fuelPage(reload) {
  const logs = (await api('/fuel-logs?limit=500')).sort((a, b) => new Date(a.filled_at) - new Date(b.filled_at));
  const editor = h('div', { class: 'editor' });
  const close = () => editor.replaceChildren();
  const open = (log, receipt) => {
    editor.replaceChildren(fuelForm(log, reload, close, receipt));
    editor.scrollIntoView({ block: 'start' });
    editor.querySelector('input').focus({ preventScroll: true });
  };
  const add = h('button', { class: 'primary', type: 'button', onclick: () => open(null) }, 'Aggiungi rifornimento');
  const file = h('input', { type: 'file', accept: 'application/pdf,.pdf', hidden: true, 'aria-label': 'Ricevuta PDF' });
  const upload = h('button', { class: 'ghost', type: 'button', onclick: () => file.click() }, 'Importa ricevuta');
  file.addEventListener('change', async () => {
    const [selected] = file.files;
    if (!selected) return;
    upload.disabled = true;
    try {
      const receipt = await api('/fuel-logs/receipt', { method: 'POST', body: selected });
      open(findLog(logs, receipt), receipt);
    } catch (error) {
      editor.replaceChildren(errorBox(error));
    } finally {
      upload.disabled = false;
      // Senza svuotarlo, scegliere di nuovo lo stesso file non farebbe nulla.
      file.value = '';
    }
  });
  const header = [h('div', { class: 'page-header' }, h('h1', {}, 'Rifornimenti'), h('div', { class: 'topbar-actions' }, file, upload, add)), editor];
  if (!logs.length) return [...header, empty('Nessun rifornimento. Puoi aggiungerli qui, anche dalla ricevuta PDF Enilive, o dall’app, nella sezione Rifornimenti.')];

  // Consumo tra due pieni con i chilometri: litri messi dopo il primo diviso i km percorsi.
  // Se mancano i litri di un rifornimento, quel tratto non si può calcolare.
  let previousKm = null;
  let litersSince = null;
  let measuredLiters = 0;
  let distance = 0;
  const rows = logs.map((log) => {
    if (litersSince !== null) litersSince = log.liters === null ? null : litersSince + log.liters;
    let consumption = null;
    if (log.full_tank && log.odometer_km !== null) {
      const km = log.odometer_km - previousKm;
      if (previousKm !== null && litersSince !== null && km > 0) {
        consumption = (litersSince / km) * 100;
        measuredLiters += litersSince;
        distance += km;
      }
      previousKm = log.odometer_km;
      litersSince = 0;
    }
    return { log, consumption };
  });
  const realConsumption = distance ? (measuredLiters / distance) * 100 : null;
  // Chi non inserisce i chilometri non vede colonne e riquadri sempre vuoti.
  const hasKm = logs.some((log) => log.odometer_km !== null);

  const sum = (items, key) => items.reduce((result, log) => result + (log[key] ?? 0), 0);
  const priced = logs.filter((log) => log.liters && log.total_eur);
  const averagePrice = priced.length ? sum(priced, 'total_eur') / sum(priced, 'liters') : null;
  const toComplete = logs.filter(incomplete).length;

  const months = new Map();
  for (const log of logs) {
    const key = toLocalInput(log.filled_at).slice(0, 7);
    const entry = months.get(key) ?? { spent: 0, liters: 0, count: 0 };
    entry.spent += log.total_eur ?? 0;
    entry.liters += log.liters ?? 0;
    entry.count += 1;
    months.set(key, entry);
  }
  const monthItems = [...months.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([key, entry]) => {
      const [year, month] = key.split('-').map(Number);
      const label = new Intl.DateTimeFormat('it-IT', { month: 'short', year: '2-digit', timeZone: 'UTC' }).format(Date.UTC(year, month - 1, 15));
      const title = new Intl.DateTimeFormat('it-IT', { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(Date.UTC(year, month - 1, 15));
      return { label, value: entry.spent, title, rows: [['Spesa', euro(entry.spent)], ['Litri', num(entry.liters, 1)], ['Rifornimenti', num(entry.count)]] };
    });
  const priceItems = logs
    .filter((log) => log.price_eur_l)
    .map((log) => ({ label: date(log.filled_at), value: log.price_eur_l, title: date(log.filled_at), rows: [['Prezzo', `${num(log.price_eur_l, 3)} €/l`], ['Litri', num(log.liters, 1)]] }));

  const spendChart = h('div', { class: 'chart', 'data-label': 'Spesa carburante per mese' });
  const orDash = (value, format) => (value === null ? '—' : format(value));
  const table = dataTable(
    [
      { label: 'Data' },
      { label: 'Pieno' },
      { label: 'Litri', numeric: true },
      { label: '€/l', numeric: true },
      { label: 'Spesa', numeric: true },
      ...(hasKm ? [{ label: 'Km', numeric: true }, { label: 'Consumo', numeric: true }] : []),
      { label: '' },
    ],
    [...rows].reverse().map(({ log, consumption }) => ({
      cells: [
        `${date(log.filled_at)} ${time(log.filled_at)}`,
        log.full_tank ? 'Sì' : 'No',
        orDash(log.liters, (value) => num(value, 2)),
        orDash(log.price_eur_l, (value) => num(value, 3)),
        orDash(log.total_eur, euro),
        ...(hasKm ? [orDash(log.odometer_km, num), orDash(consumption, (value) => `${num(value, 1)} l/100 km`)] : []),
        h('button', { class: 'ghost small', type: 'button', onclick: () => open(log) }, incomplete(log) ? 'Completa' : 'Modifica'),
      ],
    })),
  );

  setTimeout(() => barChart(spendChart, { items: monthItems, format: (value) => euro(value).replace(',00', '') }));

  return [
    ...header,
    tiles(
      tile('Spesa totale', euro(sum(logs, 'total_eur')), '', logs.length === 1 ? '1 rifornimento' : `${logs.length} rifornimenti`),
      tile('Litri', num(sum(logs, 'liters'), 1), 'l'),
      tile('Prezzo medio', num(averagePrice, 3), '€/l'),
      hasKm ? tile('Consumo reale', num(realConsumption, 1), 'l/100 km', realConsumption ? 'Tra i pieni con i chilometri' : 'Servono due pieni con litri e chilometri') : null,
      hasKm ? tile('Costo al km', realConsumption && averagePrice ? euro((realConsumption / 100) * averagePrice) : 'n/d', '', 'Solo carburante') : null,
    ),
    h(
      'div',
      { class: 'grid' },
      card('Tutti i rifornimenti', {
        wide: true,
        subtitle: toComplete ? `${toComplete} da completare con litri, prezzo o spesa` : null,
        body: table,
      }),
      card('Spesa per mese', {
        wide: true,
        body: spendChart,
        table: { columns: [{ label: 'Mese' }, { label: 'Spesa', numeric: true }], rows: monthItems.map((item) => ({ cells: [item.title, euro(item.value)] })) },
      }),
      priceItems.length >= 2
        ? card('Prezzo al litro', {
            wide: true,
            body: (() => {
              const chart = h('div', { class: 'chart', 'data-label': 'Prezzo al litro per rifornimento' });
              setTimeout(() => barChart(chart, { items: priceItems, format: (value) => num(value, 2) }));
              return chart;
            })(),
          })
        : null,
    ),
  ];
}

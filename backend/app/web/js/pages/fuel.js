import { api } from '../api.js';
import { barChart } from '../charts.js';
import { h } from '../dom.js';
import { date, euro, num } from '../format.js';
import { card, dataTable, empty, tile, tiles } from '../ui.js';

export async function fuelPage() {
  const logs = (await api('/fuel-logs?limit=500')).sort((a, b) => a.odometer_km - b.odometer_km);
  const header = h('div', { class: 'page-header' }, h('h1', {}, 'Rifornimenti'));
  if (!logs.length) return [header, empty('Nessun rifornimento. Puoi registrarli dall’app, nella sezione Rifornimenti.')];

  // Consumo tra due pieni: litri messi dopo il pieno precedente diviso i km percorsi.
  let lastFull = null;
  let litersSinceFull = 0;
  const rows = logs.map((log) => {
    litersSinceFull += log.liters;
    let consumption = null;
    if (log.full_tank) {
      if (lastFull && log.odometer_km > lastFull.odometer_km) consumption = (litersSinceFull / (log.odometer_km - lastFull.odometer_km)) * 100;
      lastFull = log;
      litersSinceFull = 0;
    }
    const pricePerLiter = log.total_eur ? log.total_eur / log.liters : null;
    return { log, consumption, pricePerLiter };
  });

  const spent = logs.reduce((sum, log) => sum + (log.total_eur ?? 0), 0);
  const liters = logs.reduce((sum, log) => sum + log.liters, 0);
  const priced = logs.filter((log) => log.total_eur);
  const averagePrice = priced.length ? priced.reduce((sum, log) => sum + log.total_eur, 0) / priced.reduce((sum, log) => sum + log.liters, 0) : null;
  const fulls = logs.filter((log) => log.full_tank);
  const realConsumption =
    fulls.length >= 2
      ? (logs.filter((log) => log.odometer_km > fulls[0].odometer_km && log.odometer_km <= fulls.at(-1).odometer_km).reduce((sum, log) => sum + log.liters, 0) /
          (fulls.at(-1).odometer_km - fulls[0].odometer_km)) *
        100
      : null;
  const distance = logs.at(-1).odometer_km - logs[0].odometer_km;

  const months = new Map();
  for (const log of logs) {
    const key = new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Rome', year: 'numeric', month: '2-digit' }).format(new Date(log.filled_at));
    const entry = months.get(key) ?? { spent: 0, liters: 0, count: 0 };
    entry.spent += log.total_eur ?? 0;
    entry.liters += log.liters;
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
  const priceItems = rows
    .filter((row) => row.pricePerLiter)
    .map((row) => ({ label: date(row.log.filled_at), value: row.pricePerLiter, title: date(row.log.filled_at), rows: [['Prezzo', `${num(row.pricePerLiter, 3)} €/l`], ['Litri', num(row.log.liters, 1)]] }));

  const spendChart = h('div', { class: 'chart', 'data-label': 'Spesa carburante per mese' });
  const table = dataTable(
    [{ label: 'Data' }, { label: 'Km', numeric: true }, { label: 'Litri', numeric: true }, { label: 'Spesa', numeric: true }, { label: '€/l', numeric: true }, { label: 'Pieno' }, { label: 'Consumo', numeric: true }],
    [...rows].reverse().map(({ log, consumption, pricePerLiter }) => ({
      cells: [
        date(log.filled_at),
        num(log.odometer_km),
        num(log.liters, 2),
        euro(log.total_eur),
        pricePerLiter ? num(pricePerLiter, 3) : 'n/d',
        log.full_tank ? 'Sì' : 'No',
        consumption ? `${num(consumption, 1)} l/100 km` : '—',
      ],
    })),
  );

  setTimeout(() => barChart(spendChart, { items: monthItems, format: (value) => euro(value).replace(',00', '') }));

  return [
    header,
    tiles(
      tile('Spesa totale', euro(spent), '', `${logs.length} rifornimenti`),
      tile('Litri', num(liters, 1), 'l'),
      tile('Prezzo medio', num(averagePrice, 3), '€/l'),
      tile('Consumo reale', num(realConsumption, 1), 'l/100 km', realConsumption ? 'Dal primo all’ultimo pieno' : 'Servono almeno due pieni'),
      tile('Costo al km', distance > 0 && realConsumption && averagePrice ? euro((realConsumption / 100) * averagePrice) : 'n/d', '', 'Solo carburante'),
    ),
    h(
      'div',
      { class: 'grid' },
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
      card('Tutti i rifornimenti', { wide: true, body: table }),
    ),
  ];
}

import { api, query } from '../api.js';
import { h } from '../dom.js';
import { dayKey, dayLabel, duration, num, shortDate, time } from '../format.js';
import { hasRoute, routeMap, speedLegend } from '../map.js';
import { empty } from '../ui.js';

const PAGE_SIZE = 50;
// Stesso limite degli schermi piccoli in app.css.
const smallScreen = window.matchMedia('(max-width: 820px)');

// I viaggi arrivano dal più recente; dentro ogni giorno vanno invece dal primo all'ultimo.
function groupByDay(trips) {
  const days = new Map();
  for (const trip of trips) {
    const key = dayKey(trip.started_at);
    if (!days.has(key)) days.set(key, { key, trips: [] });
    days.get(key).trips.unshift(trip);
  }
  return [...days.values()];
}

function dayTotals(trips) {
  const total = (name) => trips.reduce((sum, trip) => sum + (trip.stats?.[name] ?? 0), 0);
  return `${trips.length} ${trips.length === 1 ? 'viaggio' : 'viaggi'} · ${num(total('distance_km'), 1)} km · ${duration(total('duration_s'))}`;
}

function stop(kind, times, name, detail) {
  return h(
    'li',
    { class: `stop ${kind}` },
    h('span', { class: 'stop-times' }, times.map((value) => h('span', {}, value))),
    h('span', { class: 'stop-dot', 'aria-hidden': 'true' }),
    h('span', { class: 'stop-name' }, name, detail ? h('span', {}, ` · ${detail}`) : null),
  );
}

// Tra due viaggi l'auto è ferma: arrivo del primo e partenza del secondo sono la stessa sosta.
function stopAfter(trip, next) {
  if (!next) {
    if (!trip.ended_at) return stop('last', [], 'In corso');
    const nextDay = dayKey(trip.ended_at) !== dayKey(trip.started_at);
    return stop('last', [time(trip.ended_at)], 'Arrivo', nextDay ? shortDate(trip.ended_at) : null);
  }
  if (!trip.ended_at) return stop('middle', [time(next.started_at)], 'Sosta');
  const seconds = Math.max(0, (new Date(next.started_at) - new Date(trip.ended_at)) / 1000);
  return stop('middle', [time(trip.ended_at), time(next.started_at)], 'Sosta', seconds < 60 ? 'meno di 1 min' : duration(seconds));
}

function leg(trip, onHighlight) {
  const stats = trip.stats;
  const fuel = stats?.fuel_l != null ? ` · ${num(stats.fuel_l, 2)} l${stats.fuel_estimated ? '*' : ''}` : '';
  const link = h(
    'a',
    { class: 'leg', href: `#/viaggi/${trip.id}` },
    h('span', { class: 'leg-line', 'aria-hidden': 'true' }),
    h(
      'span',
      { class: 'leg-body' },
      h('span', { class: 'leg-main' }, stats ? `${num(stats.distance_km, 1)} km · ${duration(stats.duration_s)}` : 'Viaggio in corso'),
      stats ? h('span', { class: 'leg-detail' }, `Media ${num(stats.average_kmh)} · max ${num(stats.max_kmh)} km/h${fuel}`) : null,
    ),
    h('span', { class: 'leg-arrow', 'aria-hidden': 'true' }),
  );
  for (const name of ['pointerenter', 'focus']) link.addEventListener(name, () => onHighlight(trip.id));
  for (const name of ['pointerleave', 'blur']) link.addEventListener(name, () => onHighlight(null));
  return h('li', {}, link);
}

function timeline(trips, onHighlight) {
  return h(
    'ol',
    { class: 'timeline' },
    stop('first', [time(trips[0].started_at)], 'Partenza'),
    trips.map((trip, index) => [leg(trip, onHighlight), stopAfter(trip, trips[index + 1])]),
  );
}

function dayMap() {
  const container = h('div', { class: 'map', role: 'region', 'aria-label': 'Percorsi della giornata' });
  const message = h('div', { hidden: true });
  const tracks = new Map();
  let map;
  let current;

  const showMessage = (text) => {
    container.hidden = Boolean(text);
    message.hidden = !text;
    message.replaceChildren(text ? empty(text) : '');
  };
  const loadTrack = (id) => {
    if (!tracks.has(id)) {
      const request = api(`/trips/${encodeURIComponent(id)}/track`);
      request.catch(() => tracks.delete(id));
      tracks.set(id, request);
    }
    return tracks.get(id);
  };

  return {
    element: h('section', { class: 'card day-map' }, container, message, speedLegend()),
    highlight: (id) => map?.then((routes) => routes.highlight(id), () => {}),
    async show(day) {
      current = day.key;
      try {
        const loaded = await Promise.all(day.trips.map(async (trip) => ({ id: trip.id, track: await loadTrack(trip.id) })));
        const routes = loaded.filter(({ track }) => hasRoute(track));
        if (current !== day.key || !container.isConnected) return;
        showMessage(routes.length ? null : 'Nessuna posizione GPS per questa giornata.');
        if (!routes.length) return;
        map ??= routeMap(container);
        const drawn = await map;
        if (current === day.key) drawn.show(routes);
      } catch (error) {
        if (current === day.key) showMessage(error.message);
      }
    },
  };
}

export async function tripsPage(params) {
  const wanted = params.get('giorno');
  let trips = [];
  let complete = false;
  const loadPage = async () => {
    const page = await api(`/trips${query({ limit: PAGE_SIZE, before: trips.at(-1)?.started_at })}`);
    trips = trips.concat(page);
    complete = page.length < PAGE_SIZE;
  };
  // L'ultimo giorno caricato può continuare nella pagina seguente: si mostra solo quando è intero.
  const visibleDays = () => {
    const days = groupByDay(trips);
    return complete ? days : days.slice(0, -1);
  };
  const loadDays = async () => {
    const before = visibleDays().length;
    do await loadPage();
    while (!complete && visibleDays().length === before);
  };

  await loadDays();
  // Tornando da un viaggio si riapre il suo giorno, anche se non è tra i più recenti.
  while (/^\d{4}-\d{2}-\d{2}$/.test(wanted) && !complete && visibleDays().at(-1).key > wanted) await loadDays();

  const header = h('div', { class: 'page-header' }, h('h1', {}, 'Viaggi'));
  if (!trips.length) return [header, empty('Nessun viaggio sincronizzato. I viaggi arrivano qui quando il telefono si collega al server.')];

  const map = dayMap();
  const list = h('div', { class: 'days' });
  const layout = h('div', { class: 'trips-layout' }, list, map.element);
  const more = h('button', { class: 'ghost', type: 'button' }, 'Carica altri giorni');
  const feedback = h('p', { class: 'form-error', role: 'alert' });
  const cards = new Map();
  let open = null;

  // Su schermi piccoli la mappa sta dentro il giorno aperto, altrimenti accanto all'elenco.
  const placeMap = () => {
    if (!smallScreen.matches) layout.append(map.element);
    else if (open) cards.get(open).body.prepend(map.element);
  };

  const toggle = (key) => {
    const previous = cards.get(open);
    previous?.setOpen(false);
    open = open === key ? null : key;
    if (open === null) return;
    const card = cards.get(open);
    card.setOpen(true);
    // Il giorno resta nell'indirizzo, senza ricaricare la pagina.
    history.replaceState(null, '', `#/viaggi?giorno=${key}`);
    placeMap();
    map.highlight(null);
    map.show(card.day);
  };

  const dayCard = (day) => {
    const body = h('div', { id: `giorno-${day.key}`, hidden: true }, timeline(day.trips, map.highlight));
    if (day.trips.some((trip) => trip.stats?.fuel_estimated)) body.append(h('p', { class: 'footnote' }, '* Carburante stimato dal flusso d’aria.'));
    const button = h(
      'button',
      { class: 'day-header', type: 'button', 'aria-expanded': 'false', 'aria-controls': body.id },
      h('span', {}, h('span', { class: 'day-title' }, dayLabel(day.trips[0].started_at)), h('span', { class: 'day-totals' }, dayTotals(day.trips))),
      h('span', { class: 'day-arrow', 'aria-hidden': 'true' }),
    );
    button.addEventListener('click', () => {
      toggle(day.key);
      // Chiudendo un giorno più in alto la pagina si accorcia: quello scelto deve restare visibile.
      element.scrollIntoView({ block: 'nearest' });
    });
    const element = h('section', { class: 'day' }, h('h2', {}, button), body);
    const setOpen = (value) => {
      body.hidden = !value;
      button.setAttribute('aria-expanded', String(value));
    };
    return { day, element, body, setOpen };
  };

  const render = () => {
    for (const day of visibleDays()) if (!cards.has(day.key)) cards.set(day.key, dayCard(day));
    list.replaceChildren(...[...cards.values()].map((card) => card.element), feedback, ...(complete ? [] : [more]));
  };
  more.addEventListener('click', async () => {
    more.disabled = true;
    feedback.textContent = '';
    try {
      await loadDays();
      render();
    } catch (error) {
      feedback.textContent = error.message;
    } finally {
      more.disabled = false;
    }
  });
  render();
  const onResize = () => (layout.isConnected ? placeMap() : smallScreen.removeEventListener('change', onResize));
  smallScreen.addEventListener('change', onResize);

  // Dopo che il router ha inserito il contenuto nella pagina.
  setTimeout(() => {
    if (!list.isConnected) return;
    const [latest] = cards.keys();
    toggle(cards.has(wanted) ? wanted : latest);
    if (open !== latest) cards.get(open).element.scrollIntoView({ block: 'start' });
  });
  return [header, layout];
}

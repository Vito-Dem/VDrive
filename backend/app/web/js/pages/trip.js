import { api } from '../api.js';
import { lineChart, lineGroup } from '../charts.js';
import { h } from '../dom.js';
import { duration, longDate, num, time } from '../format.js';
import { card, empty, faultDescription, stateBadge, tile, tiles } from '../ui.js';

const MAP_STYLE = 'https://tiles.openfreemap.org/styles/dark';
// Stesse fasce e colori della mappa nell'app Android.
const SPEED_COLORS = [
  { max: 50, color: '#4ADE80', label: 'Sotto 50 km/h' },
  { max: 100, color: '#FBBF24', label: '50–100 km/h' },
  { max: Infinity, color: '#FF6B6B', label: 'Oltre 100 km/h' },
];
const UNKNOWN_SPEED = '#A7ADB8';

const SERIES = [
  { key: 'speed_kmh', title: 'Velocità', unit: 'km/h', digits: 0 },
  { key: 'rpm', title: 'Giri motore', unit: 'giri/min', digits: 0 },
  { key: 'coolant_c', title: 'Temperatura liquido', unit: '°C', digits: 0 },
  { key: 'load_pct', title: 'Carico motore', unit: '%', digits: 0 },
  { key: 'fuel_lph', title: 'Consumo istantaneo', unit: 'l/h', digits: 1 },
  { key: 'voltage_v', title: 'Tensione batteria', unit: 'V', digits: 1 },
  { key: 'altitude_m', title: 'Altitudine', unit: 'm', digits: 0 },
];

let mapLibrary;

function loadMapLibrary() {
  mapLibrary ??= new Promise((resolve, reject) => {
    const script = document.createElement('script');
    script.src = 'vendor/maplibre-gl.js';
    script.onload = () => resolve(window.maplibregl);
    script.onerror = () => reject(new Error('Impossibile caricare la mappa'));
    document.head.append(script);
  });
  return mapLibrary;
}

function speedColor(speed) {
  if (speed === null || speed === undefined) return UNKNOWN_SPEED;
  return SPEED_COLORS.find((band) => speed < band.max).color;
}

function trackFeatures(track) {
  const coordinates = track.geometry.coordinates;
  const speeds = track.properties.speeds_kmh;
  const features = [];
  for (let index = 1; index < coordinates.length; index += 1) {
    features.push({
      type: 'Feature',
      properties: { color: speedColor(speeds[index - 1]) },
      geometry: { type: 'LineString', coordinates: [coordinates[index - 1], coordinates[index]] },
    });
  }
  return { type: 'FeatureCollection', features };
}

async function drawMap(container, track) {
  const maplibregl = await loadMapLibrary();
  const coordinates = track.geometry.coordinates;
  const bounds = coordinates.reduce((box, point) => box.extend(point), new maplibregl.LngLatBounds(coordinates[0], coordinates[0]));
  const map = new maplibregl.Map({ container, style: MAP_STYLE, bounds, fitBoundsOptions: { padding: 32 }, attributionControl: { compact: true } });
  map.addControl(new maplibregl.NavigationControl({ showCompass: false }), 'top-right');
  map.on('load', () => {
    map.addSource('route', { type: 'geojson', data: trackFeatures(track) });
    map.addLayer({
      id: 'route',
      type: 'line',
      source: 'route',
      layout: { 'line-cap': 'round', 'line-join': 'round' },
      paint: { 'line-color': ['get', 'color'], 'line-width': 4 },
    });
    const markers = [
      [coordinates[0], 'Partenza'],
      [coordinates.at(-1), 'Arrivo'],
    ];
    for (const [point, label] of markers) {
      new maplibregl.Marker({ element: h('div', { class: `map-pin ${label === 'Partenza' ? 'start' : 'end'}`, title: label, 'aria-label': label }) }).setLngLat(point).addTo(map);
    }
  });
}

export async function tripPage(id) {
  const [trip, track, samples, faults] = await Promise.all([
    api(`/trips/${encodeURIComponent(id)}`),
    api(`/trips/${encodeURIComponent(id)}/track`),
    api(`/trips/${encodeURIComponent(id)}/samples?points=900`),
    api('/dtc-events?limit=500'),
  ]);
  const stats = trip.stats;
  const tripFaults = faults.filter((fault) => fault.trip_id === trip.id);
  const header = h(
    'div',
    { class: 'page-header' },
    h('div', {}, h('a', { class: 'back', href: '#/viaggi' }, '← Viaggi'), h('h1', {}, longDate(trip.started_at)), h('p', { class: 'muted' }, `${time(trip.started_at)} – ${trip.ended_at ? time(trip.ended_at) : 'in corso'}`)),
  );

  const summary = stats
    ? tiles(
        tile('Distanza', num(stats.distance_km, 1), 'km'),
        tile('Durata', duration(stats.duration_s)),
        tile('Velocità media', num(stats.average_kmh), 'km/h'),
        tile('Velocità massima', num(stats.max_kmh), 'km/h'),
        tile('Al minimo', num(stats.idle_pct, 1), '%'),
        tile('Carburante', num(stats.fuel_l, 2), 'l', stats.fuel_estimated ? 'Stimato' : ''),
        tile('Consumo', stats.fuel_l && stats.distance_km ? num((stats.fuel_l / stats.distance_km) * 100, 1) : 'n/d', 'l/100 km'),
      )
    : empty('Il viaggio non è ancora concluso: le statistiche arrivano alla fine.');

  const hasTrack = track.geometry.coordinates.length >= 2;
  const mapContainer = h('div', { class: 'map', role: 'region', 'aria-label': 'Percorso del viaggio' });
  const legend = h(
    'div',
    { class: 'legend' },
    SPEED_COLORS.map((band) => h('span', { class: 'legend-item' }, h('span', { class: 'legend-swatch', style: `background:${band.color}` }), band.label)),
  );

  const points = samples.map((sample) => ({ ...sample, t: new Date(sample.ts).getTime() }));
  const domain = points.length ? [points[0].t, points.at(-1).t] : [0, 1];
  const group = lineGroup();
  const charts = [];
  for (const series of SERIES) {
    const values = points.map((point) => ({ t: point.t, v: point[series.key] }));
    if (!values.some((point) => point.v !== null)) continue;
    const chart = h('div', { class: 'chart', 'data-label': series.title });
    const readout = h('span', { class: 'readout', 'aria-live': 'off' });
    const format = (value, axis) => (axis ? num(value, value % 1 ? 1 : 0) : `${num(value, series.digits)} ${series.unit}`);
    charts.push({ series, chart, readout, values, format });
  }

  const content = [
    header,
    summary,
    h(
      'div',
      { class: 'grid' },
      card('Percorso', {
        wide: true,
        subtitle: 'Colorato in base alla velocità. Le zone private non vengono registrate.',
        body: hasTrack ? [mapContainer, legend] : empty('Nessuna posizione GPS per questo viaggio.'),
      }),
      charts.map(({ series, chart, readout }) => card(series.title, { subtitle: series.unit, body: chart, extra: readout })),
      tripFaults.length
        ? card('Errori rilevati nel viaggio', {
            wide: true,
            body: h('ul', { class: 'fault-list' }, tripFaults.map((fault) => h('li', {}, h('strong', {}, fault.code), ` ${faultDescription(fault.code)}`, stateBadge(fault.state)))),
          })
        : null,
    ),
  ];

  // Dopo che il router ha inserito il contenuto nella pagina; a differenza di
  // requestAnimationFrame funziona anche con la scheda in secondo piano.
  setTimeout(() => {
    for (const { chart, readout, values, format } of charts) lineChart(chart, { points: values, domain, format, group, readout });
    if (hasTrack) {
      drawMap(mapContainer, track).catch((error) => mapContainer.replaceChildren(empty(error.message)));
    }
  });
  return content;
}

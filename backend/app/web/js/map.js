import { h } from './dom.js';

const MAP_STYLE = 'https://tiles.openfreemap.org/styles/dark';
// Stesse fasce e colori della mappa nell'app Android.
const SPEED_COLORS = [
  { max: 50, color: '#4ADE80', label: 'Sotto 50 km/h' },
  { max: 100, color: '#FBBF24', label: '50–100 km/h' },
  { max: Infinity, color: '#FF6B6B', label: 'Oltre 100 km/h' },
];
const UNKNOWN_SPEED = '#A7ADB8';

let mapLibrary;

function loadMapLibrary() {
  mapLibrary ??= new Promise((resolve, reject) => {
    const script = document.createElement('script');
    script.src = 'vendor/maplibre-gl.js';
    script.onload = () => resolve(window.maplibregl);
    script.onerror = () => {
      mapLibrary = undefined;
      reject(new Error('Impossibile caricare la mappa'));
    };
    document.head.append(script);
  });
  return mapLibrary;
}

function speedColor(speed) {
  if (speed === null || speed === undefined) return UNKNOWN_SPEED;
  return SPEED_COLORS.find((band) => speed < band.max).color;
}

export function speedLegend() {
  return h(
    'div',
    { class: 'legend' },
    SPEED_COLORS.map((band) => h('span', { class: 'legend-item' }, h('span', { class: 'legend-swatch', style: `background:${band.color}` }), band.label)),
  );
}

export const hasRoute = (track) => track.geometry.coordinates.length >= 2;

// Un'unica linea per ogni tratto dello stesso colore: segmenti troppo corti sparirebbero allontanando la mappa.
function routeFeatures(routes) {
  const features = [];
  for (const { id, track } of routes) {
    const coordinates = track.geometry.coordinates;
    const speeds = track.properties.speeds_kmh;
    let line = null;
    for (let index = 1; index < coordinates.length; index += 1) {
      const color = speedColor(speeds[index - 1]);
      if (line?.properties.color !== color) {
        line = { type: 'Feature', properties: { trip: id, color }, geometry: { type: 'LineString', coordinates: [coordinates[index - 1]] } };
        features.push(line);
      }
      line.geometry.coordinates.push(coordinates[index]);
    }
  }
  return { type: 'FeatureCollection', features };
}

// Partenza del primo viaggio, soste intermedie e arrivo dell'ultimo.
function routePins(routes) {
  const pins = routes.slice(1).map(({ track }) => ({ point: track.geometry.coordinates[0], label: 'Sosta', kind: 'pause' }));
  pins.push({ point: routes[0].track.geometry.coordinates[0], label: 'Partenza', kind: 'start' });
  pins.push({ point: routes.at(-1).track.geometry.coordinates.at(-1), label: 'Arrivo', kind: 'end' });
  return pins;
}

// Mappa di uno o più viaggi, in ordine di tempo. Il contenitore deve essere già nella pagina.
export async function routeMap(container) {
  const maplibregl = await loadMapLibrary();
  const map = new maplibregl.Map({ container, style: MAP_STYLE, center: [12.5, 42], zoom: 4, attributionControl: { compact: true } });
  map.addControl(new maplibregl.NavigationControl({ showCompass: false }), 'top-right');
  const ready = new Promise((resolve) => map.once('load', resolve)).then(() => {
    map.addSource('route', { type: 'geojson', data: routeFeatures([]) });
    map.addLayer({
      id: 'route',
      type: 'line',
      source: 'route',
      layout: { 'line-cap': 'round', 'line-join': 'round' },
      paint: { 'line-color': ['get', 'color'], 'line-width': 4 },
    });
  });
  let markers = [];
  let shown = [];

  return {
    show(routes) {
      shown = routes;
      for (const marker of markers) marker.remove();
      markers = [];
      if (routes.length) {
        // Il contenitore può essere appena ricomparso: la misura va aggiornata prima di inquadrare.
        map.resize();
        const bounds = new maplibregl.LngLatBounds();
        for (const { track } of routes) for (const point of track.geometry.coordinates) bounds.extend(point);
        map.fitBounds(bounds, { padding: 40, maxZoom: 16, animate: false });
        markers = routePins(routes).map(({ point, label, kind }) =>
          new maplibregl.Marker({ element: h('div', { class: `map-pin ${kind}`, title: label, 'aria-label': label }) }).setLngLat(point).addTo(map),
        );
      }
      ready.then(() => {
        if (shown === routes) map.getSource('route').setData(routeFeatures(routes));
      });
    },
    // Mette in evidenza un viaggio della giornata; senza identificativo li mostra tutti uguali.
    highlight(id) {
      ready.then(() => map.setPaintProperty('route', 'line-opacity', id ? ['case', ['==', ['get', 'trip'], id], 1, 0.25] : 1));
    },
  };
}

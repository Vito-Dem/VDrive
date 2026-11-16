import { AuthError, api } from './api.js';
import { hideTooltip } from './charts.js';
import { clear, h } from './dom.js';
import { dataPage } from './pages/data.js';
import { faultsPage } from './pages/faults.js';
import { fuelPage } from './pages/fuel.js';
import { overviewPage } from './pages/overview.js';
import { tripPage } from './pages/trip.js';
import { tripsPage } from './pages/trips.js';
import { errorBox, loading } from './ui.js';

const root = document.getElementById('app');
const NAV = [
  { path: '/', label: 'Panoramica' },
  { path: '/viaggi', label: 'Viaggi' },
  { path: '/errori', label: 'Errori' },
  { path: '/dati', label: 'Dati OBD' },
  { path: '/rifornimenti', label: 'Rifornimenti' },
];

function parseHash() {
  const [path, search = ''] = location.hash.replace(/^#/, '').split('?');
  return { path: path || '/', params: new URLSearchParams(search) };
}

function resolve(path, params) {
  const trip = path.match(/^\/viaggi\/([0-9a-f-]{36})$/i);
  if (trip) return { section: '/viaggi', title: 'Viaggio', load: () => tripPage(trip[1]) };
  const routes = {
    '/': { title: 'Panoramica', load: () => overviewPage(params) },
    '/viaggi': { title: 'Viaggi', load: tripsPage },
    '/errori': { title: 'Errori', load: faultsPage },
    '/dati': { title: 'Dati OBD', load: () => dataPage(params) },
    '/rifornimenti': { title: 'Rifornimenti', load: fuelPage },
  };
  return { section: path, ...(routes[path] ?? routes['/']) };
}

/* ---------- accesso ---------- */

function loginView(message) {
  const input = h('input', {
    id: 'code',
    name: 'code',
    autocomplete: 'one-time-code',
    autocapitalize: 'characters',
    spellcheck: 'false',
    placeholder: 'ABCD-EFGH-JKLM',
    required: true,
    minlength: 12,
    maxlength: 20,
  });
  const feedback = h('p', { class: 'form-error', role: 'alert' }, message ?? '');
  const submit = h('button', { type: 'submit', class: 'primary' }, 'Accedi');
  const form = h(
    'form',
    { class: 'login-card' },
    h('img', { src: 'icon.webp', alt: '', class: 'login-logo', width: 72, height: 72 }),
    h('h1', {}, 'VDrive'),
    h('p', { class: 'muted' }, 'Statistiche della tua auto. Per entrare serve un codice di abbinamento, lo stesso usato per il telefono.'),
    h('label', { for: 'code' }, 'Codice di abbinamento'),
    input,
    feedback,
    submit,
    h('p', { class: 'hint' }, 'Sul PC del server avvia deploy\\Nuovo-Codice.cmd: il codice vale 10 minuti e una sola volta.'),
  );
  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    submit.disabled = true;
    feedback.textContent = '';
    try {
      await api('/web/login', { method: 'POST', body: { code: input.value.trim(), device_name: browserName() } });
      start();
    } catch (error) {
      feedback.textContent = error instanceof AuthError ? 'Codice non valido o scaduto.' : error.message;
      submit.disabled = false;
      input.select();
    }
  });
  document.title = 'Accedi · VDrive';
  clear(root).append(h('main', { class: 'login' }, form));
  input.focus();
}

function browserName() {
  const agent = navigator.userAgent;
  const browser = /Edg\//.test(agent) ? 'Edge' : /Firefox\//.test(agent) ? 'Firefox' : /Chrome\//.test(agent) ? 'Chrome' : /Safari\//.test(agent) ? 'Safari' : 'Browser';
  const system = /Windows/.test(agent) ? 'Windows' : /Android/.test(agent) ? 'Android' : /iPhone|iPad/.test(agent) ? 'iOS' : /Mac OS/.test(agent) ? 'macOS' : /Linux/.test(agent) ? 'Linux' : '';
  return `Web · ${browser}${system ? ` su ${system}` : ''}`;
}

/* ---------- struttura ---------- */

let main;
let navLinks = [];

function shell(sessionInfo) {
  navLinks = NAV.map((item) => h('a', { href: `#${item.path}`, 'data-path': item.path }, item.label));
  const logout = h('button', { class: 'ghost small', type: 'button' }, 'Esci');
  logout.addEventListener('click', async () => {
    logout.disabled = true;
    try {
      await api('/web/logout', { method: 'POST' });
    } catch (error) {
      if (!(error instanceof AuthError)) {
        // La sessione non è stata revocata: meglio dirlo che fingere di essere usciti.
        logout.disabled = false;
        logout.textContent = 'Uscita non riuscita, riprova';
        return;
      }
    }
    loginView('Sei uscito. Per rientrare serve un nuovo codice.');
  });
  main = h('main', { class: 'content', id: 'main', tabindex: '-1' });
  clear(root).append(
    h(
      'header',
      { class: 'topbar' },
      h('a', { class: 'brand', href: '#/' }, h('img', { src: 'icon.webp', alt: '', width: 32, height: 32 }), h('span', {}, 'VDrive')),
      h('nav', { 'aria-label': 'Sezioni' }, navLinks),
      h(
        'div',
        { class: 'topbar-actions' },
        h('a', { class: 'ghost small', href: '/v1/export', download: 'vdrive-dati.json', title: 'Scarica tutti i dati del server in JSON' }, 'Esporta'),
        logout,
      ),
    ),
    main,
    h('footer', { class: 'footer' }, `Sessione: ${sessionInfo.device_name}`),
  );
}

let renderToken = 0;

async function render() {
  const { path, params } = parseHash();
  const route = resolve(path, params);
  const token = ++renderToken;
  hideTooltip();
  for (const link of navLinks) link.toggleAttribute('aria-current', link.dataset.path === route.section);
  document.title = `${route.title} · VDrive`;
  clear(main).append(loading());
  try {
    const content = await route.load();
    if (token !== renderToken) return;
    clear(main).append(...[content].flat());
    window.scrollTo(0, 0);
  } catch (error) {
    if (error instanceof AuthError) return loginView('La sessione è scaduta: inserisci un nuovo codice.');
    if (token === renderToken) clear(main).append(errorBox(error));
  }
}

async function start() {
  try {
    const sessionInfo = await api('/web/session');
    shell(sessionInfo);
    render();
  } catch (error) {
    if (error instanceof AuthError) loginView();
    else clear(root).append(h('main', { class: 'login' }, errorBox(error)));
  }
}

window.addEventListener('hashchange', () => main && render());
start();

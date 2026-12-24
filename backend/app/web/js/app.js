import { AuthError, api } from './api.js';
import { hideTooltip } from './charts.js';
import { clear, h } from './dom.js';
import { accountPage } from './pages/account.js';
import { consumptionPage } from './pages/consumption.js';
import { dataPage } from './pages/data.js';
import { faultsPage } from './pages/faults.js';
import { fuelPage } from './pages/fuel.js';
import { overviewPage } from './pages/overview.js';
import { tripPage } from './pages/trip.js';
import { tripsPage } from './pages/trips.js';
import { usersPage } from './pages/users.js';
import { EMAIL_RULES, errorBox, field, loading, PASSWORD_RULES } from './ui.js';

const root = document.getElementById('app');
const NAV = [
  { path: '/', label: 'Panoramica' },
  { path: '/viaggi', label: 'Viaggi' },
  { path: '/errori', label: 'Errori' },
  { path: '/dati', label: 'Dati OBD' },
  { path: '/rifornimenti', label: 'Rifornimenti' },
  { path: '/consumi', label: 'Consumi' },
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
    '/viaggi': { title: 'Viaggi', load: () => tripsPage(params) },
    '/errori': { title: 'Errori', load: faultsPage },
    '/dati': { title: 'Dati OBD', load: () => dataPage(params) },
    '/rifornimenti': { title: 'Rifornimenti', load: () => fuelPage(render) },
    '/consumi': { title: 'Consumi', load: () => consumptionPage(params) },
    '/account': { title: 'Account', load: () => accountPage(session, render) },
    ...(session.is_admin ? { '/utenti': { title: 'Utenti', load: () => usersPage(session, render) } } : {}),
  };
  return { section: path, ...(routes[path] ?? routes['/']) };
}

/* ---------- accesso ---------- */

// Pagina senza struttura: abbandona anche un eventuale caricamento in corso.
function publicView(title, content) {
  renderToken++;
  main = null;
  hideTooltip();
  document.title = `${title} · VDrive`;
  clear(root).append(h('main', { class: 'login' }, content));
}

function publicForm(title, intro, fields, label, action) {
  const feedback = h('p', { class: 'form-error', role: 'alert' });
  const submit = h('button', { type: 'submit', class: 'primary' }, label);
  const form = h('form', { class: 'login-card' }, h('h1', {}, title), h('p', { class: 'muted' }, intro), fields.map((item) => item.nodes), feedback, submit, loginLink());
  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    submit.disabled = true;
    feedback.textContent = '';
    try {
      await action();
    } catch (error) {
      feedback.textContent = error.message;
      submit.disabled = false;
    }
  });
  publicView(title, form);
  fields[0].input.focus();
}

function publicMessage(title, message, ...links) {
  publicView(title, h('div', { class: 'login-card' }, h('h1', {}, title), h('p', { role: 'status' }, message), links, loginLink()));
}

function loginLink() {
  return h('p', { class: 'hint' }, h('a', { href: '#/' }, 'Vai all’accesso'));
}

function forgotView() {
  const email = field('Email', { ...EMAIL_RULES, autocomplete: 'username', required: true });
  publicForm('Password dimenticata', 'Ti mandiamo un link per scegliere una nuova password.', [email], 'Invia il link', async () => {
    await api('/web/password/forgot', { method: 'POST', body: { email: email.input.value } });
    publicMessage('Controlla la posta', 'Se l’email è quella di un account, sta arrivando un messaggio con il link. Controlla anche lo spam.');
  });
}

function resetView(params) {
  const token = params.get('token');
  // Il link non resta nella cronologia del browser.
  history.replaceState(null, '', '#/reimposta-password');
  if (!token) {
    publicMessage('Nuova password', 'Il link non è valido, è scaduto o è già stato usato.', h('p', {}, h('a', { href: '#/password-dimenticata' }, 'Richiedi un nuovo link')));
    return;
  }
  const next = field('Nuova password', { type: 'password', autocomplete: 'new-password', required: true, ...PASSWORD_RULES });
  const repeat = field('Ripeti la nuova password', { type: 'password', autocomplete: 'new-password', required: true, ...PASSWORD_RULES });
  publicForm('Nuova password', 'Almeno 10 caratteri. Telefoni e browser collegati dovranno accedere di nuovo.', [next, repeat], 'Salva la password', async () => {
    if (next.input.value !== repeat.input.value) throw new Error('Le due password non coincidono.');
    await api('/web/password/reset', { method: 'POST', body: { token, password: next.input.value } });
    publicMessage('Password aggiornata', 'Ora puoi accedere con la nuova password.');
  });
}

const PUBLIC_VIEWS = { '/password-dimenticata': forgotView, '/reimposta-password': resetView };

function loginView(message) {
  // Non è di tipo email: chi non l'ha ancora impostata entra con il vecchio nome utente.
  const username = field('Email', {
    name: 'username',
    inputmode: 'email',
    autocomplete: 'username',
    autocapitalize: 'none',
    spellcheck: 'false',
    required: true,
    maxlength: 254,
  });
  const password = field('Password', {
    name: 'password',
    type: 'password',
    autocomplete: 'current-password',
    required: true,
    maxlength: 128,
  });
  const feedback = h('p', { class: 'form-error', role: 'alert' }, message ?? '');
  const submit = h('button', { type: 'submit', class: 'primary' }, 'Accedi');
  const form = h(
    'form',
    { class: 'login-card' },
    h('img', { src: 'icon.webp', alt: '', class: 'login-logo', width: 72, height: 72 }),
    h('h1', {}, 'VDrive'),
    h('p', { class: 'muted' }, 'Statistiche della tua auto. Usa lo stesso account dell’app.'),
    username.nodes,
    password.nodes,
    feedback,
    submit,
    h('p', { class: 'hint' }, h('a', { href: '#/password-dimenticata' }, 'Password dimenticata?')),
    h('p', { class: 'hint' }, 'Non hai un account? Chiedi all’amministratore.'),
  );
  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    submit.disabled = true;
    feedback.textContent = '';
    try {
      await api('/web/login', { method: 'POST', body: { username: username.input.value, password: password.input.value, device_name: browserName() } });
      start();
    } catch (error) {
      feedback.textContent = error instanceof AuthError ? 'Email o password non validi.' : error.message;
      submit.disabled = false;
      password.input.select();
    }
  });
  publicView('Accedi', form);
  username.input.focus();
}

function browserName() {
  const agent = navigator.userAgent;
  const browser = /Edg\//.test(agent) ? 'Edge' : /Firefox\//.test(agent) ? 'Firefox' : /Chrome\//.test(agent) ? 'Chrome' : /Safari\//.test(agent) ? 'Safari' : 'Browser';
  const system = /Windows/.test(agent) ? 'Windows' : /Android/.test(agent) ? 'Android' : /iPhone|iPad/.test(agent) ? 'iOS' : /Mac OS/.test(agent) ? 'macOS' : /Linux/.test(agent) ? 'Linux' : '';
  return `Web · ${browser}${system ? ` su ${system}` : ''}`;
}

/* ---------- struttura ---------- */

let main;
let session;
let navLinks = [];

function shell(sessionInfo) {
  session = sessionInfo;
  const sections = session.is_admin ? [...NAV, { path: '/utenti', label: 'Utenti' }] : NAV;
  navLinks = sections.map((item) => h('a', { href: `#${item.path}`, 'data-path': item.path }, item.label));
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
    loginView('Sei uscito.');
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
        h('a', { class: 'ghost small', href: '/v1/export', download: 'vdrive-dati.json', title: 'Scarica tutti i tuoi dati in JSON' }, 'Esporta'),
        h('a', { class: 'ghost small', href: '#/account' }, 'Account'),
        logout,
      ),
    ),
    main,
    h('footer', { class: 'footer' }, `${session.username} · ${session.device_name}`),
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
    if (error instanceof AuthError) return loginView('La sessione è scaduta: accedi di nuovo.');
    if (token === renderToken) clear(main).append(errorBox(error));
  }
}

async function start() {
  const { path, params } = parseHash();
  if (PUBLIC_VIEWS[path]) {
    PUBLIC_VIEWS[path](params);
    return;
  }
  try {
    const sessionInfo = await api('/web/session');
    shell(sessionInfo);
    render();
  } catch (error) {
    if (error instanceof AuthError) loginView();
    else clear(root).append(h('main', { class: 'login' }, errorBox(error)));
  }
}

window.addEventListener('hashchange', () => (main && !PUBLIC_VIEWS[parseHash().path] ? render() : start()));
start();

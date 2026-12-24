import { api } from '../api.js';
import { h } from '../dom.js';
import { date } from '../format.js';
import { card, field, formCard, PASSWORD_RULES } from '../ui.js';
import { deviceTable } from './account.js';

const password = (label) => field(label, { type: 'password', autocomplete: 'new-password', required: true, ...PASSWORD_RULES });

function statusButton(user, reload) {
  const button = h('button', { class: 'ghost small', type: 'button' }, user.disabled ? 'Riattiva' : 'Disattiva');
  button.addEventListener('click', async () => {
    if (!user.disabled && !confirm(`Disattivare ${user.username}? Perde subito l'accesso, ma i suoi dati restano sul server.`)) return;
    button.disabled = true;
    try {
      await api(`/web/users/${user.id}/status`, { method: 'PUT', body: { disabled: !user.disabled } });
      reload();
    } catch (error) {
      button.disabled = false;
      alert(error.message);
    }
  });
  return button;
}

// Reimpostare la password scollega tutti i dispositivi: `onReset` aggiorna l'elenco.
function resetForm(user, onReset) {
  const next = password('Nuova password');
  const form = formCard('Reimposta la password', {
    subtitle: `Almeno 10 caratteri. I dispositivi di ${user.username} dovranno accedere di nuovo.`,
    fields: [next],
    submit: 'Reimposta',
    async action() {
      await api(`/web/users/${user.id}/password`, { method: 'POST', body: { password: next.input.value } });
      next.input.value = '';
      onReset();
      return 'Password reimpostata: comunicala di persona.';
    },
  });
  form.classList.add('nested');
  return h('details', { class: 'reset' }, h('summary', {}, 'Reimposta la password'), form);
}

function userCard(user, session, reload) {
  const self = user.username === session.username;
  const devices = h('div', {}, deviceTable(user.devices, reload));
  const role = user.is_admin ? 'Amministratore' : 'Utente';
  return card(user.username, {
    wide: true,
    subtitle: `${role} dal ${date(user.created_at)}${user.disabled ? ' · disattivato' : ''}${self ? ' · sei tu' : ''}`,
    extra: self ? null : statusButton(user, reload),
    body: [devices, self ? null : resetForm(user, () => devices.replaceChildren(deviceTable([], reload)))],
  });
}

export async function usersPage(session, reload) {
  const users = await api('/web/users');
  const username = field('Nome utente', {
    autocomplete: 'off',
    autocapitalize: 'none',
    spellcheck: 'false',
    required: true,
    minlength: 3,
    maxlength: 40,
    pattern: '[A-Za-z0-9][A-Za-z0-9._\\-]+',
    title: 'Lettere, numeri, punto, trattino e trattino basso',
  });
  const first = password('Password');
  const admin = h('input', { type: 'checkbox', id: 'new-admin' });
  return [
    h(
      'div',
      { class: 'page-header' },
      h('div', {}, h('h1', {}, 'Utenti'), h('p', { class: 'muted' }, 'Ogni utente vede soltanto i propri viaggi e i propri dati, anche tu.')),
    ),
    h(
      'div',
      { class: 'grid' },
      users.map((user) => userCard(user, session, reload)),
      formCard('Nuovo utente', {
        subtitle: 'Scegli una password di almeno 10 caratteri: potrà cambiarla dalla pagina Account.',
        fields: [username, first, h('label', { class: 'check', for: 'new-admin' }, admin, ' Amministratore: può gestire gli utenti')],
        submit: 'Crea utente',
        async action() {
          await api('/web/users', {
            method: 'POST',
            body: { username: username.input.value.trim(), password: first.input.value, is_admin: admin.checked },
          });
          reload();
          return 'Utente creato.';
        },
      }),
    ),
  ];
}

import { api } from '../api.js';
import { h } from '../dom.js';
import { date, time } from '../format.js';
import { card, dataTable, empty, field, formCard, PASSWORD_RULES } from '../ui.js';

// `reload` ridisegna la pagina dopo una modifica.
export function deviceTable(devices, reload) {
  if (!devices.length) return empty('Nessun dispositivo collegato.');
  return dataTable(
    [{ label: 'Dispositivo' }, { label: 'Collegato il' }, { label: 'Ultimo accesso' }, { label: '' }],
    devices.map((device) => ({
      cells: [
        device.name,
        date(device.created_at),
        device.last_seen_at ? `${date(device.last_seen_at)} ${time(device.last_seen_at)}` : '—',
        device.current ? h('span', { class: 'muted' }, 'Questo browser') : revokeButton(device, reload),
      ],
    })),
  );
}

function revokeButton(device, reload) {
  const button = h('button', { class: 'ghost small', type: 'button' }, 'Scollega');
  button.addEventListener('click', async () => {
    if (!confirm(`Scollegare ${device.name}? Per rientrare serviranno nome utente e password.`)) return;
    button.disabled = true;
    try {
      await api(`/web/devices/${device.id}/revoke`, { method: 'POST' });
      reload();
    } catch (error) {
      button.disabled = false;
      alert(error.message);
    }
  });
  return button;
}

export async function accountPage(session, reload) {
  const devices = h('div', {}, deviceTable(await api('/web/devices'), reload));
  const current = field('Password attuale', { type: 'password', autocomplete: 'current-password', required: true, maxlength: 128 });
  const next = field('Nuova password', { type: 'password', autocomplete: 'new-password', required: true, ...PASSWORD_RULES });
  const repeat = field('Ripeti la nuova password', { type: 'password', autocomplete: 'new-password', required: true, ...PASSWORD_RULES });
  return [
    h(
      'div',
      { class: 'page-header' },
      h('div', {}, h('h1', {}, 'Account'), h('p', { class: 'muted' }, `${session.username}${session.is_admin ? ' · amministratore' : ''}`)),
    ),
    h(
      'div',
      { class: 'grid' },
      card('Dispositivi collegati', {
        wide: true,
        subtitle: 'Telefoni e browser che usano il tuo account. Scollega subito quelli che non riconosci o che hai perso.',
        body: devices,
      }),
      formCard('Cambia password', {
        subtitle: 'Almeno 10 caratteri. Gli altri dispositivi dovranno accedere di nuovo.',
        fields: [current, next, repeat],
        submit: 'Cambia password',
        async action() {
          if (next.input.value !== repeat.input.value) throw new Error('Le due password nuove non coincidono.');
          await api('/web/password', { method: 'POST', body: { current_password: current.input.value, new_password: next.input.value } });
          for (const item of [current, next, repeat]) item.input.value = '';
          devices.replaceChildren(deviceTable(await api('/web/devices'), reload));
          return 'Password cambiata.';
        },
      }),
    ),
  ];
}

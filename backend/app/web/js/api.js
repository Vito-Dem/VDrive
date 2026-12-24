export class AuthError extends Error {}

export async function api(path, { method = 'GET', body } = {}) {
  const file = body instanceof Blob;
  const response = await fetch(`/v1${path}`, {
    method,
    credentials: 'same-origin',
    headers: body ? { 'Content-Type': file ? 'application/pdf' : 'application/json' } : {},
    body: body && !file ? JSON.stringify(body) : body,
  });
  if (response.status === 401) throw new AuthError('Sessione scaduta');
  if (!response.ok) {
    let detail;
    try {
      detail = (await response.json()).detail;
    } catch {
      detail = null;
    }
    throw new Error(typeof detail === 'string' ? detail : `Errore del server (${response.status})`);
  }
  return response.status === 204 ? null : response.json();
}

export function query(params) {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null) search.set(key, value instanceof Date ? value.toISOString() : value);
  }
  return `?${search}`;
}

const LOCALE = 'it-IT';
export const TIME_ZONE = 'Europe/Rome';

const numberFormats = new Map();

export function num(value, digits = 0) {
  if (value === null || value === undefined || Number.isNaN(value)) return 'n/d';
  if (!numberFormats.has(digits)) {
    numberFormats.set(
      digits,
      new Intl.NumberFormat(LOCALE, { minimumFractionDigits: digits, maximumFractionDigits: digits }),
    );
  }
  return numberFormats.get(digits).format(value);
}

export function euro(value) {
  if (value === null || value === undefined) return 'n/d';
  return new Intl.NumberFormat(LOCALE, { style: 'currency', currency: 'EUR' }).format(value);
}

export function duration(seconds) {
  if (!seconds) return '0 min';
  const minutes = Math.round(seconds / 60);
  if (minutes < 60) return `${minutes} min`;
  return `${Math.floor(minutes / 60)} h ${minutes % 60} min`;
}

const dateFormat = new Intl.DateTimeFormat(LOCALE, { timeZone: TIME_ZONE, day: 'numeric', month: 'short', year: 'numeric' });
const shortDateFormat = new Intl.DateTimeFormat(LOCALE, { timeZone: TIME_ZONE, day: 'numeric', month: 'short' });
const timeFormat = new Intl.DateTimeFormat(LOCALE, { timeZone: TIME_ZONE, hour: '2-digit', minute: '2-digit' });
const weekdayFormat = new Intl.DateTimeFormat(LOCALE, { timeZone: TIME_ZONE, weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' });

export const date = (value) => dateFormat.format(new Date(value));
export const shortDate = (value) => shortDateFormat.format(new Date(value));
export const time = (value) => timeFormat.format(new Date(value));
export const longDate = (value) => weekdayFormat.format(new Date(value));

const dayKeyFormat = new Intl.DateTimeFormat('sv-SE', { timeZone: TIME_ZONE, year: 'numeric', month: '2-digit', day: '2-digit' });
const dayFormat = new Intl.DateTimeFormat(LOCALE, { timeZone: TIME_ZONE, weekday: 'long', day: 'numeric', month: 'long' });

// Giorno italiano "AAAA-MM-GG": si può confrontare e ordinare come testo.
export const dayKey = (value) => dayKeyFormat.format(new Date(value));

export function dayLabel(value) {
  const day = dayKey(value);
  const today = dayKey(Date.now());
  if (day === today) return 'Oggi';
  // Mezzogiorno UTC di ieri: resta nel giorno giusto anche al cambio dell'ora.
  if (day === dayKey(Date.parse(`${today}T12:00:00Z`) - 86_400_000)) return 'Ieri';
  const label = day.slice(0, 4) === today.slice(0, 4) ? dayFormat.format(new Date(value)) : longDate(value);
  return label[0].toUpperCase() + label.slice(1);
}

// Data e ora italiane "AAAA-MM-GGTHH:MM" per i campi datetime-local, qualunque sia il fuso del browser.
const inputFormat = new Intl.DateTimeFormat('sv-SE', { timeZone: TIME_ZONE, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' });
export const toLocalInput = (value) => inputFormat.format(new Date(value)).replace(' ', 'T');

export function fromLocalInput(text) {
  const wanted = Date.parse(`${text}:00Z`);
  const offset = (instant) => Date.parse(`${toLocalInput(instant)}:00Z`) - instant;
  // Il secondo passaggio corregge le ore vicine al cambio dell'ora legale.
  return new Date(wanted - offset(wanted - offset(wanted)));
}

// I periodi aggregati arrivano come date locali "AAAA-MM-GG": vanno lette senza fuso.
export function periodLabel(isoDate, bucket, long = false) {
  const [year, month, day] = isoDate.split('-').map(Number);
  const value = new Date(Date.UTC(year, month - 1, day, 12));
  const options = { timeZone: 'UTC' };
  if (bucket === 'month') Object.assign(options, { month: long ? 'long' : 'short', year: long || month === 1 ? 'numeric' : undefined });
  else Object.assign(options, { day: 'numeric', month: 'short' });
  const label = new Intl.DateTimeFormat(LOCALE, options).format(value);
  return bucket === 'week' && long ? `Settimana dal ${label}` : label;
}

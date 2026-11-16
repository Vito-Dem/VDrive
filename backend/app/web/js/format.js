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

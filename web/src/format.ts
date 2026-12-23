import type { Order, Point, Status } from './api';

export const rupees = (amount: number) => `₹${amount.toLocaleString('en-IN')}`;

export const clock = (iso: string) =>
  new Date(iso).toLocaleTimeString('en-IN', { hour: 'numeric', minute: '2-digit' });

export const day = (iso: string) => new Date(iso).toLocaleDateString('en-IN', { day: 'numeric', month: 'short' });

/** The part of the long id that people can read out to each other. */
export const shortId = (orderId: string) => orderId.slice(-4).toUpperCase();

export function km(a: Point, b: Point): number {
  const rad = Math.PI / 180;
  const h =
    Math.sin(((b.lat - a.lat) * rad) / 2) ** 2 +
    Math.cos(a.lat * rad) * Math.cos(b.lat * rad) * Math.sin(((b.lng - a.lng) * rad) / 2) ** 2;
  return 2 * 6371 * Math.asin(Math.sqrt(h));
}

export const distance = (value: number) =>
  value < 0.95 ? `${Math.max(50, Math.round((value * 1000) / 50) * 50)} m` : `${value.toFixed(1)} km`;

/** A guess for people choosing a kitchen: 20 minutes to cook, then the ride at 20 km/h on roads 1.4 times as long. */
export const roughMinutes = (away: number) => Math.ceil((20 + ((away * 1.4) / 20) * 60) / 5) * 5;

/** Moves from a towards b by at most the given distance. */
export function stepTowards(a: Point, b: Point, stepKm: number): Point {
  const total = km(a, b);
  if (total <= stepKm) return b;
  const part = stepKm / total;
  return { lat: a.lat + (b.lat - a.lat) * part, lng: a.lng + (b.lng - a.lng) * part };
}

export const statusSince = (order: Order) => order.timeline.at(-1)?.at ?? order.created_at;

export const minutesSince = (iso: string, now: number) => Math.max(0, Math.floor((now - Date.parse(iso)) / 60_000));

export const isOpen = (status: Status) => status !== 'DELIVERED' && status !== 'CANCELLED';

export const STATUS_WORDS: Record<Status, string> = {
  PLACED: 'Placed',
  ACCEPTED: 'Cooking',
  READY: 'Ready',
  PICKED_UP: 'On the way',
  DELIVERED: 'Delivered',
  CANCELLED: 'Cancelled',
};

/** Support answers are written for logs as well as people: drop ids, status codes and the technical note. */
export function readableAnswer(answer: string): string {
  return answer
    .replace(/\s*\(Generated directly[^)]*\)/g, '')
    .replace(/^About your most recent order \S+: /, '')
    .replace(/\border_[0-9a-f-]{36}\b/g, (id) => shortId(id))
    .replace(/\(total: (\d+)\)/g, (_, total) => `(${rupees(Number(total))})`)
    .replace(/\b(PLACED|ACCEPTED|READY|PICKED_UP|DELIVERED|CANCELLED)\b/g, (s) => STATUS_WORDS[s as Status].toLowerCase())
    .trim();
}

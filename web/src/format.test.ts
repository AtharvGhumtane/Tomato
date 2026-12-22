import { expect, test } from 'vitest';
import { readEvents } from './api';
import { km, readableAnswer, stepTowards } from './format';

test('events split across network chunks are put back together', () => {
  const first = readEvents('event:snapshot\ndata:{"a":1}\n\n:heartbeat\n\nevent:update\nda');
  expect(first.events).toEqual(['{"a":1}']);
  expect(readEvents(first.rest + 'ta:{"a":2}\n\n')).toEqual({ events: ['{"a":2}'], rest: '' });
});

test('support answers lose ids, status codes and the technical note', () => {
  const raw =
    'Order order_ca8df425-4c6a-4fdb-8ebd-8afa24a664c8 is currently PICKED_UP (total: 1100). ETA is 2 minutes. (Generated directly from verified order/tracking data; AI assistant key is not configured.)';
  expect(readableAnswer(raw)).toBe('Order 64C8 is currently on the way (₹1,100). ETA is 2 minutes.');
});

test('a test ride never passes its target', () => {
  const from = { lat: 19.07, lng: 72.87 };
  const to = { lat: 19.08, lng: 72.88 };
  expect(km(stepTowards(from, to, 0.5), from)).toBeCloseTo(0.5, 2);
  expect(stepTowards(from, to, 5)).toEqual(to);
});

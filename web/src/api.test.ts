import { afterEach, expect, test, vi } from 'vitest';
import { api } from './api';

const answer = (status: number, message: string) => {
  vi.stubGlobal('sessionStorage', { getItem: () => null });
  vi.stubGlobal('fetch', async () => new Response(JSON.stringify({ error: { message } }), { status }));
};
afterEach(() => vi.unstubAllGlobals());

test('refusals written for people are shown, others are put in plain words', async () => {
  answer(409, 'Solkadhi is sold out');
  await expect(api.createOrder({}, 'key')).rejects.toThrow('Solkadhi is sold out');
  answer(409, 'Illegal transition PLACED -> READY');
  await expect(api.setStatus('order_1', 'READY')).rejects.toThrow('This changed a moment ago');
  answer(429, 'Too many requests; retry after the time in the Retry-After header');
  await expect(api.login('a', 'b')).rejects.toThrow('Wait a few seconds');
});

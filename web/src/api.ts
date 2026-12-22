export type Role = 'CUSTOMER' | 'RESTAURANT' | 'RIDER' | 'ADMIN';
export type Status = 'PLACED' | 'ACCEPTED' | 'READY' | 'PICKED_UP' | 'DELIVERED' | 'CANCELLED';
export type Point = { lat: number; lng: number };
export type MenuItem = { section: string; name: string; description: string; price: number; vegetarian: boolean };
export type Restaurant = { id: string; name: string; location: Point; menu: MenuItem[] };
export type Order = {
  id: string;
  status: Status;
  payment_state: 'PAID' | 'UNPAID';
  total: number;
  restaurant: { id: string; name: string };
  assigned_rider_id: string | null;
  pickup: Point;
  dropoff: Point;
  created_at: string;
  items: { name: string; quantity: number; unit_price: number }[];
  timeline: { status: Status; at: string }[];
};
export type Offer = {
  offer_id: string;
  order_id: string;
  expires_at: string;
  batched_with_order_id: string | null;
  pickup: Point | null;
  dropoff: Point | null;
};
export type Tracking = {
  status: Status;
  riderLocation: (Point & { receivedAt: string }) | null;
  etaMinutes: number | null;
  stale: boolean;
};
export type Area = Point & {
  waiting_orders: number;
  online_riders: number;
  free_slots: number;
  oldest_wait_seconds: number;
  surge: boolean;
};
export type Delay = {
  category: string;
  evidence: string;
  delayed: boolean | null;
  minutes_in_status: number | null;
  expected_minutes: number | null;
};

const TOKEN_KEY = 'tomato.token';
export const SIGNED_OUT = 'tomato:signed-out';

/** Kept per browser tab, so a customer, a kitchen and a rider can be open side by side. */
export const tokenStore = {
  get: () => sessionStorage.getItem(TOKEN_KEY),
  set: (token: string) => sessionStorage.setItem(TOKEN_KEY, token),
  clear: () => sessionStorage.removeItem(TOKEN_KEY),
};

export class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

const FALLBACK_MESSAGE: Record<number, string> = {
  403: 'This account is not allowed to do that.',
  404: 'That no longer exists.',
  409: 'This changed a moment ago. Check the latest state and try again.',
  410: 'That offer has expired.',
  429: 'Too many requests. Wait a few seconds and try again.',
};

async function toError(response: Response): Promise<ApiError> {
  const body = await response.json().catch(() => null);
  const message = body?.error?.message;
  return new ApiError(
    response.status,
    FALLBACK_MESSAGE[response.status] ?? (message || 'The server did not respond properly. Try again in a moment.'),
  );
}

async function send(path: string, init: RequestInit = {}): Promise<Response> {
  const token = tokenStore.get();
  const headers = new Headers(init.headers);
  if (token) headers.set('Authorization', `Bearer ${token}`);
  if (init.body) headers.set('Content-Type', 'application/json');
  let response: Response;
  try {
    response = await fetch(path, { ...init, headers });
  } catch (error) {
    if (init.signal?.aborted) throw error;
    throw new ApiError(0, 'No connection to the server. Check your internet and try again.');
  }
  if (response.status === 401 && token) {
    tokenStore.clear();
    window.dispatchEvent(new Event(SIGNED_OUT));
  }
  if (!response.ok) throw await toError(response);
  return response;
}

const get = async <T>(path: string): Promise<T> => (await send(path)).json();
const post = async <T>(path: string, body: unknown = {}, headers?: HeadersInit): Promise<T> =>
  (await send(path, { method: 'POST', body: JSON.stringify(body), headers })).json();

export const api = {
  login: async (login: string, password: string) => {
    try {
      return await post<{ token: string }>('/api/auth/login', { login, password });
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) {
        throw new ApiError(401, 'That login and password do not match.');
      }
      throw error;
    }
  },
  restaurants: async () => (await get<{ restaurants: Restaurant[] }>('/api/restaurants')).restaurants,
  orders: async () => (await get<{ orders: Order[] }>('/api/orders')).orders,
  createOrder: (body: unknown, key: string) => post<{ id: string }>('/api/orders', body, { 'Idempotency-Key': key }),
  pay: (orderId: string) => post('/api/payments/demo', { order_id: orderId }),
  setStatus: (orderId: string, status: Status, reason?: string) =>
    post(`/api/orders/${orderId}/status`, { status, reason }),
  ask: async (orderId: string, question: string) =>
    (await post<{ answer: string }>('/api/support/ask', { order_id: orderId, question })).answer,
  sendLocation: (riderId: string, point: Point) => post(`/api/riders/${riderId}/location`, point),
  offers: async (riderId: string) => (await get<{ offers: Offer[] }>(`/api/riders/${riderId}/offers`)).offers,
  accept: (riderId: string, offerId: string) => post(`/api/riders/${riderId}/offers/${offerId}/accept`),
  surge: async () => (await get<{ areas: Area[] }>('/api/admin/dispatch/surge')).areas,
  delay: (orderId: string) => get<Delay>(`/api/admin/orders/${orderId}/delay-category`),
};

/** Splits complete server-sent events off the front of the buffer and returns what is left over. */
export function readEvents(buffer: string): { events: string[]; rest: string } {
  const blocks = buffer.replaceAll('\r\n', '\n').split('\n\n');
  const rest = blocks.pop() ?? '';
  const events = blocks
    .map((block) =>
      block
        .split('\n')
        .filter((line) => line.startsWith('data:'))
        .map((line) => line.slice(5).trimStart())
        .join('\n'),
    )
    .filter(Boolean);
  return { events, rest };
}

/** EventSource cannot send an Authorization header, so the stream is read with fetch. */
export function trackOrder(orderId: string, onUpdate: (t: Tracking) => void, onConnected: (ok: boolean) => void) {
  const abort = new AbortController();
  const run = async () => {
    while (!abort.signal.aborted) {
      try {
        const response = await send(`/api/orders/${orderId}/track`, { signal: abort.signal });
        const reader = response.body!.pipeThrough(new TextDecoderStream()).getReader();
        onConnected(true);
        let buffer = '';
        for (;;) {
          const { value, done } = await reader.read();
          if (done) break;
          const { events, rest } = readEvents(buffer + value);
          buffer = rest;
          events.forEach((event) => onUpdate(JSON.parse(event)));
        }
      } catch (error) {
        if (abort.signal.aborted) return;
        if (error instanceof ApiError && [401, 403, 404].includes(error.status)) return;
      }
      if (abort.signal.aborted) return;
      onConnected(false);
      await new Promise((resolve) => setTimeout(resolve, 3000));
    }
  };
  void run();
  return () => abort.abort();
}

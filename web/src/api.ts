export type Role = 'CUSTOMER' | 'RESTAURANT' | 'RIDER' | 'ADMIN';
export type Status = 'PLACED' | 'ACCEPTED' | 'READY' | 'PICKED_UP' | 'DELIVERED' | 'CANCELLED';
export type Point = { lat: number; lng: number };
export type JoinableRole = Exclude<Role, 'ADMIN'>;
export type Vehicle = 'BICYCLE' | 'SCOOTER' | 'MOTORCYCLE';
type RestaurantDetails = Point & { name: string };
export type RoleRequest = { role: JoinableRole; vehicle?: Vehicle; restaurant?: RestaurantDetails };
export type RoleView = {
  role: Role;
  status: 'PENDING' | 'APPROVED' | 'REJECTED';
  reason: string | null;
  vehicle: Vehicle | null;
  restaurant: RestaurantDetails | null;
};
export type Profile = {
  id: string;
  role: Role;
  name: string;
  /** Missing for demo and admin accounts, which cannot be changed. */
  email: string | null;
  has_password: boolean;
  google_linked: boolean;
  member_since: string;
  roles: RoleView[];
};
type Session = { token: string };
export type GoogleResult = { next: 'DONE' | 'SIGN_UP' | 'LINK'; email: string; name: string; session: Session | null };
export type Application = {
  id: string;
  role: 'RESTAURANT' | 'RIDER';
  status: RoleView['status'];
  name: string;
  email: string;
  vehicle: Vehicle | null;
  restaurant_name: string | null;
  lat: number | null;
  lng: number | null;
  reason: string | null;
  applied_at: string;
};
export type Dish = { section: string; name: string; description: string; price: number; vegetarian: boolean; available: boolean };
export type MenuItem = Dish & { id: number };
export type Restaurant = {
  id: string;
  name: string;
  location: Point;
  rating: number | null;
  rating_count: number;
  menu: MenuItem[];
};
export type Search = { text: string; vegetarian: boolean; sort: 'DISTANCE' | 'RATING' | 'NAME'; near: Point };
export type Review = { id: string; author: string | null; stars: number; comment: string | null; hidden: boolean; created_at: string };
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
  review_stars: number | null;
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

/** These endpoints explain refusals in words meant for people, such as which dish is sold out. */
const EXPLAINS_ITSELF = /^\/api\/(auth\/|restaurants|admin\/(applications|reviews)|orders$|orders\/[^/]+\/review$)/;

async function toError(path: string, response: Response): Promise<ApiError> {
  const body = await response.json().catch(() => null);
  const message = body?.error?.message;
  if (message && response.status !== 429 && response.status < 500 && EXPLAINS_ITSELF.test(path)) {
    return new ApiError(response.status, message);
  }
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
  if (!response.ok) throw await toError(path, response);
  return response;
}

const get = async <T>(path: string): Promise<T> => (await send(path)).json();
const post = async <T>(path: string, body: unknown = {}, headers?: HeadersInit): Promise<T> =>
  (await send(path, { method: 'POST', body: JSON.stringify(body), headers })).json();
/** For requests that are answered without a body. */
const command = async (method: string, path: string, body?: unknown): Promise<void> => {
  await send(path, { method, body: body === undefined ? undefined : JSON.stringify(body) });
};

function searchQuery({ text, vegetarian, sort, near }: Search): string {
  const query = new URLSearchParams({ q: text, vegetarian: String(vegetarian), sort, lat: String(near.lat), lng: String(near.lng) });
  return `?${query}`;
}

export const api = {
  login: async (login: string, password: string) => {
    try {
      return await post<Session>('/api/auth/login', { login, password });
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) {
        throw new ApiError(401, 'That login and password do not match.');
      }
      throw error;
    }
  },
  signUp: (body: { name: string; email: string; password: string } & RoleRequest) => post<Session>('/api/auth/signup', body),
  me: () => get<Profile>('/api/auth/me'),
  rename: (name: string) => post<Profile>('/api/auth/me', { name }),
  changePassword: (current: string, next: string) =>
    command('POST', '/api/auth/me/password', { current_password: current, new_password: next }),
  addRole: (role: RoleRequest) => post<Session>('/api/auth/roles', role),
  switchRole: (role: Role) => post<Session>('/api/auth/switch', { role }),
  googleStatus: () => get<{ enabled: boolean }>('/api/auth/google'),
  googleFinish: (body: { password?: string; name?: string; role?: RoleRequest }) => post<GoogleResult>('/api/auth/google/finish', body),
  restaurants: async (search?: Search) =>
    (await get<{ restaurants: Restaurant[] }>(`/api/restaurants${search ? searchQuery(search) : ''}`)).restaurants,
  myRestaurants: async () => (await get<{ restaurants: Restaurant[] }>('/api/restaurants/mine')).restaurants,
  addDish: (restaurantId: string, dish: Dish) => command('POST', `/api/restaurants/${restaurantId}/menu`, dish),
  updateDish: (restaurantId: string, dishId: number, dish: Dish) => command('PUT', `/api/restaurants/${restaurantId}/menu/${dishId}`, dish),
  removeDish: (restaurantId: string, dishId: number) => command('DELETE', `/api/restaurants/${restaurantId}/menu/${dishId}`),
  reviews: async (restaurantId: string) => (await get<{ reviews: Review[] }>(`/api/restaurants/${restaurantId}/reviews`)).reviews,
  review: (orderId: string, stars: number, comment: string) => command('POST', `/api/orders/${orderId}/review`, { stars, comment }),
  hideReview: (reviewId: string, hidden: boolean) => command('POST', `/api/admin/reviews/${reviewId}/visibility`, { hidden }),
  applications: async (status: RoleView['status']) =>
    (await get<{ applications: Application[] }>(`/api/admin/applications?status=${status}`)).applications,
  decide: (id: string, approve: boolean, reason?: string) => command('POST', `/api/admin/applications/${id}/decision`, { approve, reason }),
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

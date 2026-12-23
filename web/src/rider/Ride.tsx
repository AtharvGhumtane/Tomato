import { House, Store } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { api, type Offer, type Order, type Point, type Restaurant } from '../api';
import { distance, isOpen, km, shortId, stepTowards } from '../format';
import { useAction, useNow, usePoll, useStored } from '../hooks';
import { MapView, type Marker } from '../Map';
import { useSession } from '../session';
import { Button, Problem } from '../ui';

const PING_MS = 3000;
const TEST_STEP_KM = 0.15;
const OFFER_SECONDS = 30;

function OfferCard({ offer, me, kitchens, now, onAccept, busy }: { offer: Offer; me: Point; kitchens: Restaurant[]; now: number; onAccept: () => void; busy: boolean }) {
  const left = Math.max(0, Math.ceil((Date.parse(offer.expires_at) - now) / 1000));
  const { pickup, dropoff } = offer;
  const kitchen = pickup && kitchens.find((k) => km(k.location, pickup) < 0.02);
  if (left === 0) return null;
  return (
    <li className="offer">
      <p className="offer-left">
        <svg viewBox="0 0 64 64" aria-hidden="true">
          <circle cx="32" cy="32" r="28" />
          <circle cx="32" cy="32" r="28" pathLength={OFFER_SECONDS} strokeDasharray={`${left} ${OFFER_SECONDS}`} />
        </svg>
        <strong>{left}</strong> seconds to accept
      </p>
      <h2>{kitchen?.name ?? 'New delivery'}</h2>
      {offer.batched_with_order_id && <p className="offer-pair">Goes with order {shortId(offer.batched_with_order_id)}, which you are collecting</p>}
      <dl>
        {pickup && (
          <div>
            <dt>
              <Store size={18} aria-hidden="true" /> To the kitchen
            </dt>
            <dd>{distance(km(me, pickup))}</dd>
          </div>
        )}
        {pickup && dropoff && (
          <div>
            <dt>
              <House size={18} aria-hidden="true" /> Then to the customer
            </dt>
            <dd>{distance(km(pickup, dropoff))}</dd>
          </div>
        )}
      </dl>
      <Button busy={busy} onClick={onAccept}>
        Accept delivery
      </Button>
    </li>
  );
}

function Job({ order, me, onChange }: { order: Order; me: Point; onChange: () => Promise<void> }) {
  const { busy, error, run } = useAction();
  const collecting = order.status !== 'PICKED_UP';
  const target = collecting ? order.pickup : order.dropoff;
  const next = collecting ? 'PICKED_UP' : 'DELIVERED';
  return (
    <li className="job">
      <p className="hint">Order {shortId(order.id)}</p>
      <h2>{collecting ? `Collect from ${order.restaurant.name}` : 'Take it to the customer'}</h2>
      <p className="job-far">{km(me, target) < 0.05 ? 'You are here' : `${distance(km(me, target))} to go`}</p>
      <p>{order.items.map((i) => `${i.quantity} × ${i.name}`).join(', ')}</p>
      <Button busy={!!busy} onClick={() => run(next, async () => (await api.setStatus(order.id, next), onChange()))}>
        {collecting ? 'I have the food' : 'Delivered'}
      </Button>
      <Problem>{error}</Problem>
    </li>
  );
}

export function Ride() {
  const riderId = useSession().user!.id;
  const [online, setOnline] = useStored(`tomato.online.${riderId}`, false, sessionStorage);
  const [source, setSource] = useStored<'test' | 'gps'>('tomato.source', 'test', sessionStorage);
  const [me, setMe] = useStored<Point>('tomato.me', { lat: 19.0735, lng: 72.875 }, sessionStorage);
  const [gpsProblem, setGpsProblem] = useState<string>();
  const [pingProblem, setPingProblem] = useState<string>();
  const now = useNow(1000);
  const action = useAction();
  const kitchens = usePoll(api.restaurants, 300_000);
  const orders = usePoll(api.orders, 3_000);
  const offers = usePoll(() => (online ? api.offers(riderId) : Promise.resolve([])), 2_000);

  // Food already on the bike is delivered before the next pickup
  const jobs = (orders.data ?? [])
    .filter((o) => isOpen(o.status))
    .toSorted((a, b) => Number(b.status === 'PICKED_UP') - Number(a.status === 'PICKED_UP') || a.created_at.localeCompare(b.created_at));
  const next = jobs.find((j) => j.status !== 'PICKED_UP') ?? jobs[0];
  const target = next && (next.status === 'PICKED_UP' ? next.dropoff : next.pickup);

  const live = useRef({ me, target });
  live.current = { me, target };

  useEffect(() => {
    if (!online || source !== 'gps') return;
    const watch = navigator.geolocation.watchPosition(
      ({ coords }) => {
        setGpsProblem(undefined);
        setMe({ lat: coords.latitude, lng: coords.longitude });
      },
      () => setGpsProblem('Your phone is not sharing its location. Allow it in the browser settings.'),
      { enableHighAccuracy: true },
    );
    return () => navigator.geolocation.clearWatch(watch);
  }, [online, source, setMe]);

  useEffect(() => {
    if (!online) return;
    const ping = async () => {
      let at = live.current.me;
      if (source === 'test' && live.current.target) {
        at = stepTowards(at, live.current.target, TEST_STEP_KM);
        setMe(at);
      }
      try {
        await api.sendLocation(riderId, at);
        setPingProblem(undefined);
      } catch (e) {
        setPingProblem((e as Error).message);
      }
    };
    void ping();
    const timer = setInterval(ping, PING_MS);
    return () => clearInterval(timer);
  }, [online, source, riderId, setMe]);

  const accept = (offer: Offer) =>
    action.run(offer.offer_id, async () => {
      try {
        await api.accept(riderId, offer.offer_id);
      } finally {
        await Promise.all([offers.reload(), orders.reload()]);
      }
    });

  const markers: Marker[] = [
    { id: 'me', kind: 'rider', at: me, label: 'You' },
    ...jobs.flatMap((j): Marker[] => [
      ...(j.status !== 'PICKED_UP' ? [{ id: `k${j.id}`, kind: 'kitchen' as const, at: j.pickup, label: j.restaurant.name }] : []),
      { id: `h${j.id}`, kind: 'home', at: j.dropoff, label: `Customer, order ${shortId(j.id)}` },
    ]),
  ];
  const waiting = online && offers.data?.length === 0 && jobs.length === 0;

  return (
    <div className="ride">
      <div className="ride-map">
        <MapView label="Your route" markers={markers} line={target && [me, target]} fitKey={jobs.map((j) => j.id + j.status).join()} center={me} />
      </div>
      <div className="ride-side">
        <div className={online ? 'ride-top ride-on' : 'ride-top'}>
          <h1>{online ? 'You are online' : 'You are offline'}</h1>
          <Button look={online ? 'line' : 'solid'} onClick={() => setOnline(!online)}>
            {online ? 'Go offline' : 'Go online'}
          </Button>
        </div>
        <Problem>{action.error ?? pingProblem ?? gpsProblem ?? orders.error}</Problem>
        {!online && jobs.length === 0 && <p>Go online to get deliveries near you.</p>}
        {waiting && <p>Looking for deliveries near you. Keep this page open.</p>}
        {online && !!offers.data?.length && (
          <ul aria-live="assertive">
            {offers.data.map((o) => (
              <OfferCard key={o.offer_id} offer={o} me={me} kitchens={kitchens.data ?? []} now={now} busy={action.busy === o.offer_id} onAccept={() => accept(o)} />
            ))}
          </ul>
        )}
        <ul>
          {jobs.map((j) => (
            <Job key={j.id} order={j} me={me} onChange={orders.reload} />
          ))}
        </ul>
        <fieldset className="source">
          <legend>Location</legend>
          <label>
            <input type="radio" name="source" checked={source === 'test'} onChange={() => setSource('test')} />
            Test ride: drives to each stop by itself, faster than real traffic
          </label>
          <label>
            <input type="radio" name="source" checked={source === 'gps'} onChange={() => setSource('gps')} />
            This phone's GPS
          </label>
        </fieldset>
      </div>
    </div>
  );
}

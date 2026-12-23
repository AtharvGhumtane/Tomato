import { ShieldCheck, ShoppingBag } from 'lucide-react';
import { useEffect } from 'react';
import { Link, useNavigate } from 'react-router';
import { api, type Point } from '../api';
import { useBasket } from '../basket';
import { distance, km, rupees } from '../format';
import { useAction, usePoll } from '../hooks';
import { MapView } from '../Map';
import { DishPhoto } from '../photos';
import { Button, Empty, LocateButton, Problem } from '../ui';

const ATTEMPT = 'tomato.attempt';

/** The same basket keeps the same key, so pressing the button twice or retrying cannot order twice. */
function attemptKey(body: unknown): string {
  const content = JSON.stringify(body);
  const saved = JSON.parse(sessionStorage.getItem(ATTEMPT) ?? 'null');
  if (saved?.content === content) return saved.key;
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  const key = 'web-' + Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  sessionStorage.setItem(ATTEMPT, JSON.stringify({ content, key }));
  return key;
}

export function Checkout() {
  const basket = useBasket();
  const navigate = useNavigate();
  const { data, reload } = usePoll(api.restaurants, 30_000);
  const { busy, error, run } = useAction();
  const kitchen = data?.find((r) => r.id === basket.restaurantId);
  const soldOut = kitchen
    ? basket.lines.filter((l) => !kitchen.menu.some((m) => m.name === l.name && m.available)).map((l) => l.name)
    : [];

  useEffect(() => {
    if (kitchen) basket.reprice(kitchen);
    // eslint-disable-next-line
  }, [kitchen]);

  if (!basket.count) {
    return (
      <Empty icon={ShoppingBag} title="Your basket is empty">
        <Link to="/">Pick a kitchen</Link>
      </Empty>
    );
  }

  const away = kitchen && km(kitchen.location, basket.address);
  const tooFar = away !== undefined && away > 10;

  const order = () =>
    run('order', async () => {
      const body = {
        restaurant_id: basket.restaurantId,
        items: basket.lines.map((l) => ({ name: l.name, quantity: l.quantity, unit_price: l.price })),
        delivery_address: basket.address,
      };
      const { id } = await api.createOrder(body, attemptKey(body)).catch((e) => {
        void reload(); // The menu may have changed since this page loaded
        throw e;
      });
      // The order exists now. If paying fails, its page offers to pay again.
      await api.pay(id).catch(() => undefined);
      sessionStorage.removeItem(ATTEMPT);
      basket.clear();
      navigate(`/orders/${id}`);
    });

  const markers = [
    { id: 'home', kind: 'home' as const, at: basket.address, label: 'Deliver here' },
    ...(kitchen ? [{ id: 'kitchen', kind: 'kitchen' as const, at: kitchen.location, label: kitchen.name }] : []),
  ];

  return (
    <div className="checkout">
      <section>
        <h1 className="title">Where should it go?</h1>
        <p className="hint">Tap the map or drag the pin to your door.</p>
        <div className="checkout-map">
          <MapView label="Delivery address" markers={markers} fitKey={kitchen?.id} onPick={(p: Point) => basket.setAddress(p)} />
        </div>
        <LocateButton onFound={basket.setAddress} />
      </section>
      <aside className="bill bill-on bill-still" aria-label="Your order">
        <h2>{kitchen?.name ?? 'Your order'}</h2>
        {away !== undefined && <p className="hint">{distance(away)} from your door</p>}
        <ul className="bill-lines">
          {basket.lines.map((l) => (
            <li key={l.name}>
              <DishPhoto dish={l.name} />
              <span>
                {l.quantity} × {l.name}
              </span>
              <span>{rupees(l.price * l.quantity)}</span>
            </li>
          ))}
          <li className="bill-total">
            <span>Total</span>
            <span>{rupees(basket.total)}</span>
          </li>
        </ul>
        <Button onClick={order} busy={!!busy} disabled={!kitchen || tooFar || soldOut.length > 0}>
          {busy ? 'Placing your order…' : `Pay ${rupees(basket.total)}`}
        </Button>
        {tooFar && <Problem>This address is too far from the kitchen. Move the pin within 10 km.</Problem>}
        {soldOut.length > 0 ? (
          <>
            <Problem>{soldOut.join(' and ')} just sold out.</Problem>
            <Button look="line" onClick={() => basket.remove(soldOut)}>
              Order without {soldOut.length === 1 ? 'it' : 'them'}
            </Button>
          </>
        ) : (
          <Problem>{error}</Problem>
        )}
        <p className="hint bill-safe">
          <ShieldCheck size={16} aria-hidden="true" /> Demo payment. No money is taken.
        </p>
      </aside>
    </div>
  );
}

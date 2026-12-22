import { Link } from 'react-router';
import { api, type Restaurant } from '../api';
import { useBasket } from '../basket';
import { distance, isOpen, km, rupees, STATUS_WORDS } from '../format';
import { usePoll } from '../hooks';
import { Problem, Sign } from '../ui';

const serves = (r: Restaurant) => [...new Set(r.menu.map((m) => m.section))].join(', ');
const priceRange = (r: Restaurant) => {
  const prices = r.menu.map((m) => m.price);
  return `${rupees(Math.min(...prices))} to ${rupees(Math.max(...prices))}`;
};

export function Home() {
  const { address } = useBasket();
  const kitchens = usePoll(api.restaurants, 60_000);
  const orders = usePoll(api.orders, 8_000);
  const open = orders.data?.filter((o) => isOpen(o.status)) ?? [];
  const near = kitchens.data?.toSorted((a, b) => km(a.location, address) - km(b.location, address));

  return (
    <>
      {open.length > 0 && (
        <ul className="running" aria-label="Orders in progress">
          {open.slice(0, 3).map((o) => (
            <li key={o.id}>
              <Link to={`/orders/${o.id}`}>
                <strong>{o.restaurant.name}</strong>
                <span>{o.payment_state === 'UNPAID' ? 'Not paid yet' : STATUS_WORDS[o.status]}</span>
                <span className="running-go">Follow order</span>
              </Link>
            </li>
          ))}
        </ul>
      )}
      <h1 className="title">What are you hungry for?</h1>
      <Problem>{kitchens.error}</Problem>
      <ul className="street" aria-busy={!near}>
        {near?.map((r) => (
          <li key={r.id}>
            <Link to={`/kitchen/${r.id}`}>
              <Sign id={r.id} name={r.name} as="h2" />
              <span className="shop-facts">
                <span>{serves(r)}</span>
                <span>{priceRange(r)}</span>
                <span>{distance(km(r.location, address))} away</span>
              </span>
            </Link>
          </li>
        ))}
        {!near && !kitchens.error && [1, 2, 3, 4].map((n) => <li key={n} className="street-wait" />)}
      </ul>
    </>
  );
}

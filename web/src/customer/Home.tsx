import { useState } from 'react';
import { Link } from 'react-router';
import { api, type Restaurant, type Search } from '../api';
import { useBasket } from '../basket';
import { distance, isOpen, km, rupees, STATUS_WORDS } from '../format';
import { useDelayed, usePoll } from '../hooks';
import { Empty, Problem, Rating, Sign } from '../ui';

const SORTS: [Search['sort'], string][] = [
  ['DISTANCE', 'Nearest first'],
  ['RATING', 'Best rated first'],
  ['NAME', 'By name'],
];

/** A search shows the dishes it found; otherwise the parts of the menu say enough. */
const serves = (r: Restaurant, searching: boolean) =>
  searching ? r.menu.slice(0, 4).map((m) => m.name).join(', ') : [...new Set(r.menu.map((m) => m.section))].join(', ');

function priceRange(r: Restaurant): string {
  const prices = r.menu.map((m) => m.price);
  const [low, high] = [Math.min(...prices), Math.max(...prices)];
  return low === high ? rupees(low) : `${rupees(low)} to ${rupees(high)}`;
}

export function Home() {
  const { address } = useBasket();
  const [text, setText] = useState('');
  const [vegetarian, setVegetarian] = useState(false);
  const [sort, setSort] = useState<Search['sort']>('DISTANCE');
  const search: Search = { text: useDelayed(text.trim(), 300), vegetarian, sort, near: address };
  const kitchens = usePoll(() => api.restaurants(search), 60_000, JSON.stringify(search));
  const orders = usePoll(api.orders, 8_000);
  const open = orders.data?.filter((o) => isOpen(o.status)) ?? [];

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
      <div className="search" role="search">
        <input type="search" value={text} onChange={(e) => setText(e.target.value)} maxLength={100} placeholder="Dosa, biryani, vada pav" aria-label="Search kitchens and dishes" />
        <select value={sort} onChange={(e) => setSort(e.target.value as Search['sort'])} aria-label="Order of kitchens">
          {SORTS.map(([value, words]) => (
            <option key={value} value={value}>
              {words}
            </option>
          ))}
        </select>
        <label className="check">
          <input type="checkbox" checked={vegetarian} onChange={(e) => setVegetarian(e.target.checked)} />
          Only vegetarian
        </label>
      </div>
      <Problem>{kitchens.error}</Problem>
      {kitchens.data?.length === 0 && (
        <Empty title={search.text ? `Nobody nearby makes “${search.text}”` : 'No kitchen is open'}>Try another dish or a shorter word.</Empty>
      )}
      <ul className="street" aria-busy={!kitchens.data}>
        {kitchens.data?.map((r) => (
          <li key={r.id}>
            <Link to={`/kitchen/${r.id}`}>
              <Sign id={r.id} name={r.name} as="h2" />
              <span className="shop-facts">
                <span>{serves(r, !!search.text)}</span>
                <Rating value={r.rating} count={r.rating_count} />
                <span>{priceRange(r)}</span>
                <span>{distance(km(r.location, address))} away</span>
              </span>
            </Link>
          </li>
        ))}
        {!kitchens.data && !kitchens.error && [1, 2, 3, 4].map((n) => <li key={n} className="street-wait" />)}
      </ul>
    </>
  );
}

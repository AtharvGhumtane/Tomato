import { ChevronRight, Clock3, Leaf, MapPin, Search as SearchIcon, SearchX } from 'lucide-react';
import { useState } from 'react';
import { Link } from 'react-router';
import { api, type Order, type Restaurant, type Search } from '../api';
import { useBasket } from '../basket';
import { distance, isOpen, km, roughMinutes, rupees, STATUS_WORDS } from '../format';
import { useDelayed, usePoll } from '../hooks';
import { coverDish, DishPhoto, photoFor } from '../photos';
import { DietMark, Empty, Problem, Rating } from '../ui';

const SORTS: [Search['sort'], string][] = [
  ['DISTANCE', 'Nearest first'],
  ['RATING', 'Best rated first'],
  ['NAME', 'By name'],
];

const CRAVINGS = ['Biryani', 'Dosa', 'Tiffin', 'Vada pav', 'Kebab', 'Pav bhaji', 'Idli', 'Paneer tikka', 'Puri', 'Thali', 'Coffee', 'Samosa', 'Phirni'];

const sections = (r: Restaurant) => [...new Set(r.menu.map((m) => m.section))].join(', ');

/** One dish from each kitchen in turn, so no kitchen fills the row. */
function dishesToTry(kitchens: Restaurant[]) {
  const menus = kitchens.map((kitchen) => kitchen.menu.filter((m) => m.available && photoFor(m.name)).map((dish) => ({ kitchen, dish })));
  return [0, 1, 2].flatMap((n) => menus.flatMap((menu) => menu[n] ?? [])).slice(0, 12);
}

const Running = ({ orders }: { orders: Order[] }) => (
  <ul className="running" aria-label="Orders in progress">
    {orders.slice(0, 3).map((o) => (
      <li key={o.id}>
        <Link to={`/orders/${o.id}`}>
          <DishPhoto dish={o.items[0]?.name ?? ''} />
          <span>
            <strong>{o.restaurant.name}</strong>
            <span className="running-now">{o.payment_state === 'UNPAID' ? 'Not paid yet' : STATUS_WORDS[o.status]}</span>
          </span>
          <span className="running-go">
            Follow order <ChevronRight size={18} aria-hidden="true" />
          </span>
        </Link>
      </li>
    ))}
  </ul>
);

function KitchenCard({ kitchen, searching }: { kitchen: Restaurant; searching: boolean }) {
  const { address } = useBasket();
  const away = km(kitchen.location, address);
  return (
    <li>
      <Link to={`/kitchen/${kitchen.id}`}>
        <DishPhoto dish={coverDish(kitchen)} className="shop-photo" />
        <span className="shop-top">
          <h2>{kitchen.name}</h2>
          <Rating value={kitchen.rating} count={kitchen.rating_count} orNew />
        </span>
        <span className="shop-serves">{searching ? kitchen.menu.slice(0, 4).map((m) => m.name).join(', ') : sections(kitchen)}</span>
        <span className="shop-facts">
          <span>
            <Clock3 size={16} aria-hidden="true" /> About {roughMinutes(away)} min
          </span>
          <span>
            <MapPin size={16} aria-hidden="true" /> {distance(away)} away
          </span>
          <span>From {rupees(Math.min(...kitchen.menu.map((m) => m.price)))}</span>
        </span>
      </Link>
    </li>
  );
}

export function Home() {
  const { address } = useBasket();
  const [text, setText] = useState('');
  const [vegetarian, setVegetarian] = useState(false);
  const [sort, setSort] = useState<Search['sort']>('DISTANCE');
  const search: Search = { text: useDelayed(text.trim(), 300), vegetarian, sort, near: address };
  const kitchens = usePoll(() => api.restaurants(search), 60_000, JSON.stringify(search));
  const everything = usePoll(api.restaurants, 300_000);
  const orders = usePoll(api.orders, 8_000);
  const open = orders.data?.filter((o) => isOpen(o.status)) ?? [];
  const searching = !!search.text;

  const all = everything.data ?? [];
  // Each craving shows a dish that searching for it will find
  const cravings = CRAVINGS.flatMap((words) => {
    const found = all.flatMap((r) => r.menu).filter((m) => m.name.toLowerCase().includes(words.toLowerCase()));
    const dish = found.find((m) => photoFor(m.name)) ?? found[0];
    return dish ? [{ words, dish: dish.name }] : [];
  });
  const dishes = dishesToTry(all).filter(({ dish }) => !vegetarian || dish.vegetarian);

  return (
    <>
      <div className="hero">
        <img src="/food/hero.webp" alt="" />
        <h1>What are you hungry for?</h1>
        <label className="hero-search">
          <SearchIcon size={22} aria-hidden="true" />
          <input type="search" value={text} onChange={(e) => setText(e.target.value)} maxLength={100} placeholder="Search for a dish or a kitchen" aria-label="Search kitchens and dishes" />
        </label>
      </div>
      {open.length > 0 && <Running orders={open} />}
      {cravings.length > 0 && (
        <ul className="cravings" aria-label="Popular searches">
          {cravings.map(({ words: c, dish }) => (
            <li key={c}>
              <button className="craving" aria-pressed={text === c} onClick={() => setText(text === c ? '' : c)}>
                <DishPhoto dish={dish} />
                {c}
              </button>
            </li>
          ))}
        </ul>
      )}
      {!searching && dishes.length > 0 && (
        <section className="tries">
          <h2 className="heading">Dishes to try</h2>
          <ul>
            {dishes.map(({ kitchen, dish }) => (
              <li key={kitchen.id + dish.id}>
                <Link to={`/kitchen/${kitchen.id}`}>
                  <DishPhoto dish={dish.name} />
                  <span className="try-name">
                    <DietMark vegetarian={dish.vegetarian} /> {dish.name}
                  </span>
                  <span className="hint">{kitchen.name}</span>
                  <span className="price">{rupees(dish.price)}</span>
                </Link>
              </li>
            ))}
          </ul>
        </section>
      )}
      <div className="shops-top">
        <h2 className="heading">{searching ? `Kitchens with “${search.text}”` : 'Kitchens near you'}</h2>
        <label className="chip">
          <input type="checkbox" checked={vegetarian} onChange={(e) => setVegetarian(e.target.checked)} />
          <Leaf size={16} aria-hidden="true" /> Only vegetarian
        </label>
        <select className="chip" value={sort} onChange={(e) => setSort(e.target.value as Search['sort'])} aria-label="Order of kitchens">
          {SORTS.map(([value, words]) => (
            <option key={value} value={value}>
              {words}
            </option>
          ))}
        </select>
      </div>
      <Problem>{kitchens.error}</Problem>
      {kitchens.data?.length === 0 && (
        <Empty icon={SearchX} title={searching ? `Nobody nearby makes “${search.text}”` : 'No kitchen is open'}>
          Try another dish or a shorter word.
        </Empty>
      )}
      <ul className="street" aria-busy={!kitchens.data}>
        {kitchens.data?.map((r) => <KitchenCard key={r.id} kitchen={r} searching={searching} />)}
        {!kitchens.data && !kitchens.error && [1, 2, 3].map((n) => <li key={n} className="street-wait" />)}
      </ul>
    </>
  );
}

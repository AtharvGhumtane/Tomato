import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { api, type MenuItem } from '../api';
import { useBasket } from '../basket';
import { rupees } from '../format';
import { usePoll } from '../hooks';
import { DropReview, ReviewList } from '../Reviews';
import { DietMark, Empty, Problem, Rating, Sign } from '../ui';

function Stepper({ restaurantId, item }: { restaurantId: string; item: MenuItem }) {
  const { quantityOf, change, remove } = useBasket();
  const quantity = quantityOf(restaurantId, item.name);
  if (!item.available) {
    return quantity ? (
      <button className="add" onClick={() => remove([item.name])} aria-label={`Remove ${item.name}`}>
        Remove
      </button>
    ) : (
      <span className="sold-out">Sold out</span>
    );
  }
  if (!quantity) {
    return (
      <button className="add" onClick={() => change(restaurantId, item, 1)} aria-label={`Add ${item.name}`}>
        Add
      </button>
    );
  }
  return (
    <span className="stepper">
      <button onClick={() => change(restaurantId, item, -1)} aria-label={`One less ${item.name}`}>
        −
      </button>
      <output aria-label={`${item.name} in basket`}>{quantity}</output>
      <button onClick={() => change(restaurantId, item, 1)} aria-label={`One more ${item.name}`}>
        +
      </button>
    </span>
  );
}

export function Menu() {
  const { id = '' } = useParams();
  const basket = useBasket();
  const { data, error, reload } = usePoll(api.restaurants, 60_000);
  const [sent, setSent] = useState(0);
  const kitchen = data?.find((r) => r.id === id);
  if (error && !data) return <Problem>{error}</Problem>;
  if (!data) return <p className="hint">Opening the menu…</p>;
  if (!kitchen) {
    return (
      <Empty title="This kitchen is not here">
        <Link to="/">See the kitchens that are open</Link>
      </Empty>
    );
  }
  const sections = [...new Set(kitchen.menu.map((m) => m.section))];
  const mine = basket.restaurantId === id && basket.count > 0;
  const other = basket.restaurantId !== id && basket.count > 0 ? data.find((r) => r.id === basket.restaurantId) : undefined;

  return (
    <div className="menu">
      <div className="menu-sign">
        <Sign id={id} name={kitchen.name} as="h1" />
      </div>
      <div className="menu-list">
        {other && <p className="notice">Your basket has food from {other.name}. Adding something here starts a new basket.</p>}
        {sections.map((section) => (
          <section key={section}>
            <h2>{section}</h2>
            <ul>
              {kitchen.menu
                .filter((m) => m.section === section)
                .map((m) => (
                  <li key={m.id} className={m.available ? 'dish' : 'dish dish-out'}>
                    <DietMark vegetarian={m.vegetarian} />
                    <div>
                      <h3>{m.name}</h3>
                      {m.description && <p>{m.description}</p>}
                    </div>
                    <span className="price">{rupees(m.price)}</span>
                    <Stepper restaurantId={id} item={m} />
                  </li>
                ))}
            </ul>
          </section>
        ))}
        <section>
          <h2>Reviews</h2>
          <Rating value={kitchen.rating} count={kitchen.rating_count} />
          <DropReview key={id} restaurant={kitchen} onDone={() => (setSent(sent + 1), reload())} />
          <ReviewList key={sent} restaurantId={id} />
        </section>
      </div>
      <aside className={mine ? 'bill bill-on' : 'bill'} aria-label="Basket">
        <h2>Basket</h2>
        {mine ? (
          <>
            <ul className="bill-lines">
              {basket.lines.map((l) => (
                <li key={l.name}>
                  <span>
                    {l.quantity} × {l.name}
                  </span>
                  <span>{rupees(l.price * l.quantity)}</span>
                </li>
              ))}
            </ul>
            <Link to="/checkout" className="btn btn-solid bill-go">
              <span>Choose address</span>
              <span>{rupees(basket.total)}</span>
            </Link>
          </>
        ) : (
          <p className="hint">Add a dish to start your order.</p>
        )}
      </aside>
    </div>
  );
}

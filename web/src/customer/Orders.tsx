import { ReceiptText } from 'lucide-react';
import { Link } from 'react-router';
import { api } from '../api';
import { clock, day, rupees, STATUS_WORDS } from '../format';
import { usePoll } from '../hooks';
import { DishPhoto } from '../photos';
import { Empty, Problem } from '../ui';

export function Orders() {
  const { data, error } = usePoll(api.orders, 10_000);
  return (
    <>
      <h1 className="title">Your orders</h1>
      <Problem>{error}</Problem>
      {data?.length === 0 && (
        <Empty icon={ReceiptText} title="Nothing ordered yet">
          <Link to="/">Find something to eat</Link>
        </Empty>
      )}
      <ul className="ledger">
        {data?.map((o) => (
          <li key={o.id}>
            <Link to={`/orders/${o.id}`}>
              <DishPhoto dish={o.items[0]?.name ?? ''} />
              <span className="ledger-what">
                <strong>{o.restaurant.name}</strong>
                <span>{o.items.map((i) => `${i.quantity} × ${i.name}`).join(', ')}</span>
                <span className="ledger-when">
                  {day(o.created_at)}, {clock(o.created_at)}
                </span>
                {o.status === 'DELIVERED' && <span className="ledger-review">{o.review_stars ? `You gave ${o.review_stars} of 5 stars` : 'Tell others how it was'}</span>}
              </span>
              <span className={`state state-${o.status}`}>{o.payment_state === 'UNPAID' && o.status === 'PLACED' ? 'Not paid' : STATUS_WORDS[o.status]}</span>
              <span className="price">{rupees(o.total)}</span>
            </Link>
          </li>
        ))}
      </ul>
    </>
  );
}

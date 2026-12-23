import { Bell, CookingPot, PackageCheck, type LucideIcon } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { api, type Order, type Status } from '../api';
import { minutesSince, shortId, statusSince } from '../format';
import { useAction, useNow, usePoll } from '../hooks';
import { Button, Problem } from '../ui';

// Minutes before a ticket turns red; the same limits the server uses to call an order late
const COLUMNS: { status: Status; title: string; icon: LucideIcon; limit: number; empty: string }[] = [
  { status: 'PLACED', title: 'New', icon: Bell, limit: 5, empty: 'New orders appear here by themselves.' },
  { status: 'ACCEPTED', title: 'Cooking', icon: CookingPot, limit: 20, empty: 'Nothing on the stove.' },
  { status: 'READY', title: 'Waiting for rider', icon: PackageCheck, limit: 15, empty: 'Nothing on the counter.' },
];
const REASONS = ['Out of ingredients', 'Kitchen is closing', 'Too many orders'];

function Ticket({ order, limit, now, onChange }: { order: Order; limit: number; now: number; onChange: () => Promise<void> }) {
  const { busy, error, run } = useAction();
  const [rejecting, setRejecting] = useState(false);
  const minutes = minutesSince(statusSince(order), now);
  const move = (status: Status, reason?: string) => run(status, async () => (await api.setStatus(order.id, status, reason), onChange()));

  return (
    <li className={minutes > limit ? 'ticket ticket-late' : 'ticket'}>
      <header>
        <strong className="ticket-no">{shortId(order.id)}</strong>
        <span>{order.restaurant.name}</span>
        <span className="ticket-age">{minutes < 1 ? 'now' : `${minutes} min`}</span>
      </header>
      <ul>
        {order.items.map((i) => (
          <li key={i.name}>
            <strong>{i.quantity}</strong> {i.name}
          </li>
        ))}
      </ul>
      {rejecting ? (
        <div className="reject" role="group" aria-label="Why can't you make this?">
          <p>Why can't you make this?</p>
          {REASONS.map((r) => (
            <Button key={r} look="line" busy={!!busy} onClick={() => move('CANCELLED', r)}>
              {r}
            </Button>
          ))}
          <Button look="quiet" onClick={() => setRejecting(false)}>
            Keep the order
          </Button>
        </div>
      ) : (
        <footer>
          {order.status === 'PLACED' && (
            <Button busy={busy === 'ACCEPTED'} onClick={() => move('ACCEPTED')}>
              Start cooking
            </Button>
          )}
          {order.status === 'ACCEPTED' && (
            <Button busy={busy === 'READY'} onClick={() => move('READY')}>
              Food is ready
            </Button>
          )}
          {order.status === 'READY' && <span className="ticket-note">{order.assigned_rider_id ? 'Rider is coming' : 'Finding a rider'}</span>}
          <Button look="quiet" onClick={() => setRejecting(true)}>
            {order.status === 'PLACED' ? 'Reject' : 'Cancel'}
          </Button>
        </footer>
      )}
      <Problem>{error}</Problem>
    </li>
  );
}

export function Board() {
  const { data, error, reload } = usePoll(api.orders, 3_000);
  const mine = usePoll(api.myRestaurants, 60_000);
  const empty = mine.data?.filter((r) => r.menu.length === 0) ?? [];
  const now = useNow(15_000);
  const [kitchen, setKitchen] = useState('');
  const all = data ?? [];
  const names = new Map(all.map((o) => [o.restaurant.id, o.restaurant.name]));
  const shown = all.filter((o) => !kitchen || o.restaurant.id === kitchen);
  const unpaid = shown.filter((o) => o.status === 'PLACED' && o.payment_state === 'UNPAID').length;
  const fresh = all.filter((o) => o.status === 'PLACED' && o.payment_state === 'PAID').length;

  useEffect(() => {
    document.title = fresh ? `(${fresh}) New orders` : 'Kitchen, Tomato Live';
    return () => void (document.title = 'Tomato Live');
  }, [fresh]);

  return (
    <>
      <div className="board-top">
        <h1 className="title">Kitchen</h1>
        <label>
          Show
          <select value={kitchen} onChange={(e) => setKitchen(e.target.value)}>
            <option value="">All kitchens</option>
            {[...names].map(([id, name]) => (
              <option key={id} value={id}>
                {name}
              </option>
            ))}
          </select>
        </label>
        {unpaid > 0 && <p className="hint">{unpaid === 1 ? '1 more order is' : `${unpaid} more orders are`} waiting for payment.</p>}
      </div>
      <Problem>{error}</Problem>
      {empty.map((r) => (
        <p key={r.id} className="notice board-notice">
          Customers cannot see {r.name} yet, because its menu is empty. <Link to="/menu">Add the first dish</Link>
        </p>
      ))}
      <div className="board">
        {COLUMNS.map((c) => {
          const tickets = shown
            .filter((o) => o.status === c.status && o.payment_state === 'PAID')
            .toSorted((a, b) => statusSince(a).localeCompare(statusSince(b)));
          return (
            <section key={c.status} className={`lane lane-${c.status}`} aria-label={c.title}>
              <h2>
                <c.icon size={20} aria-hidden="true" /> {c.title} <span>{tickets.length}</span>
              </h2>
              {data && tickets.length === 0 && <p className="hint">{c.empty}</p>}
              <ul>
                {tickets.map((o) => (
                  <Ticket key={o.id} order={o} limit={c.limit} now={now} onChange={reload} />
                ))}
              </ul>
            </section>
          );
        })}
      </div>
    </>
  );
}

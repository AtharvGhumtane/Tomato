import { Bike, Check, CookingPot, House, PackageCheck, ReceiptText, SendHorizontal, type LucideIcon } from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import { Link, useParams } from 'react-router';
import { api, trackOrder, type Order, type Status, type Tracking } from '../api';
import { clock, isOpen, readableAnswer, rupees, shortId } from '../format';
import { useAction, usePoll } from '../hooks';
import { MapView, type Marker } from '../Map';
import { DishPhoto } from '../photos';
import { RateOrder } from '../Reviews';
import { Button, Empty, Problem } from '../ui';

const STEPS: [Status, string, LucideIcon][] = [
  ['PLACED', 'Order placed', ReceiptText],
  ['ACCEPTED', 'Kitchen started', CookingPot],
  ['READY', 'Food ready', PackageCheck],
  ['PICKED_UP', 'Rider left', Bike],
  ['DELIVERED', 'At your door', House],
];
const RANK = Object.fromEntries(STEPS.map(([s], i) => [s, i])) as Record<Status, number>;

function headline(order: Order, status: Status, hasRider: boolean): string {
  switch (status) {
    case 'PLACED':
      return order.payment_state === 'UNPAID' ? 'Pay to send this to the kitchen' : `Waiting for ${order.restaurant.name} to accept`;
    case 'ACCEPTED':
      return 'Your food is being cooked';
    case 'READY':
      return hasRider ? 'Your rider is going to the kitchen' : 'Food is ready, finding a rider';
    case 'PICKED_UP':
      return 'Your food is on the way';
    case 'DELIVERED':
      return 'Delivered. Enjoy your meal';
    case 'CANCELLED':
      return 'This order was cancelled';
  }
}

function Ask({ orderId }: { orderId: string }) {
  const [talk, setTalk] = useState<{ question: string; answer: string }[]>([]);
  const [question, setQuestion] = useState('');
  const { busy, error, run } = useAction();
  const ask = (text: string) =>
    run('ask', async () => {
      const answer = readableAnswer(await api.ask(orderId, text));
      setTalk((t) => [...t, { question: text, answer }]);
      setQuestion('');
    });
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (question.trim()) void ask(question.trim());
  };
  return (
    <section className="ask">
      <h2>Ask about this order</h2>
      <dl aria-live="polite">
        {talk.map((t, i) => (
          <div key={i}>
            <dt>{t.question}</dt>
            <dd>{t.answer}</dd>
          </div>
        ))}
      </dl>
      {talk.length === 0 && (
        <p className="ask-ideas">
          {['Is it running late?', 'When will it arrive?'].map((q) => (
            <button key={q} onClick={() => ask(q)} disabled={!!busy}>
              {q}
            </button>
          ))}
        </p>
      )}
      <form onSubmit={submit}>
        <input value={question} onChange={(e) => setQuestion(e.target.value)} maxLength={300} aria-label="Your question" placeholder="Type a question" />
        <Button busy={!!busy}>
          {busy ? 'Checking…' : 'Ask'} <SendHorizontal size={18} aria-hidden="true" />
        </Button>
      </form>
      <Problem>{error}</Problem>
    </section>
  );
}

export function Track() {
  const { id = '' } = useParams();
  const { data: orders, error, reload } = usePoll(api.orders, 5_000);
  const [live, setLive] = useState<Tracking>();
  const [connected, setConnected] = useState(true);
  const action = useAction();
  const order = orders?.find((o) => o.id === id);
  const finished = order && !isOpen(order.status);
  const known = !!order;

  useEffect(() => {
    if (!known || finished) return;
    return trackOrder(id, setLive, setConnected);
  }, [id, known, finished]);

  // The live stream can be ahead of the order list; fetch the new step's time as soon as it moves
  useEffect(() => {
    if (live?.status) void reload();
  }, [live?.status, reload]);

  if (error && !orders) return <Problem>{error}</Problem>;
  if (!orders) return <p className="hint">Finding your order…</p>;
  if (!order) {
    return (
      <Empty title="We can't find that order">
        <Link to="/orders">See your orders</Link>
      </Empty>
    );
  }

  const status = live && order.status !== 'CANCELLED' && (RANK[live.status] ?? 9) > RANK[order.status] ? live.status : order.status;
  const rider = isOpen(status) ? live?.riderLocation : null;
  const eta = rider && !live?.stale ? live?.etaMinutes : null;
  const at = Object.fromEntries(order.timeline.map((s) => [s.status, s.at])) as Partial<Record<Status, string>>;
  const markers: Marker[] = [
    { id: 'kitchen', kind: 'kitchen', at: order.pickup, label: order.restaurant.name },
    { id: 'home', kind: 'home', at: order.dropoff, label: 'Your door' },
    ...(rider ? [{ id: 'rider', kind: 'rider' as const, at: rider, label: 'Your rider' }] : []),
  ];
  const line = rider ? (status === 'PICKED_UP' ? [rider, order.dropoff] : [rider, order.pickup, order.dropoff]) : [order.pickup, order.dropoff];

  return (
    <div className="track">
      <div className="track-map">
        <MapView label="Where your order is" markers={markers} line={line} fitKey={`${id}${!!rider}`} />
      </div>
      <div className="track-side">
        <div className="track-head" aria-live="polite">
          <p className="hint">
            {order.restaurant.name}, order {shortId(order.id)}
          </p>
          <h1>{headline(order, status, !!order.assigned_rider_id || !!rider)}</h1>
          {eta != null && (
            <p className="eta">
              <strong>{eta}</strong> min
            </p>
          )}
          {rider && live?.stale && <p className="notice">The rider's phone has lost signal. This is their last known place.</p>}
          {!connected && isOpen(status) && <p className="notice">Reconnecting to live tracking…</p>}
        </div>

        {status === 'CANCELLED' ? (
          <p>{order.payment_state === 'PAID' ? `${rupees(order.total)} is marked for refund. Our team handles refunds by hand.` : 'You were not charged.'}</p>
        ) : (
          <ol className="line">
            {STEPS.map(([step, words, Icon], i) => {
              const done = i < RANK[status] || status === 'DELIVERED';
              return (
                <li key={step} className={done ? 'done' : i === RANK[status] ? 'now' : ''} aria-current={i === RANK[status] ? 'step' : undefined}>
                  <span className="line-icon">{done ? <Check size={17} aria-hidden="true" /> : <Icon size={17} aria-hidden="true" />}</span>
                  <span>{words}</span>
                  <time>{at[step] ? clock(at[step]) : ''}</time>
                </li>
              );
            })}
          </ol>
        )}

        {order.status === 'DELIVERED' && <RateOrder order={order} onDone={reload} />}

        {status === 'PLACED' && (
          <div className="row">
            {order.payment_state === 'UNPAID' && (
              <Button busy={action.busy === 'pay'} onClick={() => action.run('pay', async () => (await api.pay(id), reload()))}>
                Pay {rupees(order.total)}
              </Button>
            )}
            <Button look="line" busy={action.busy === 'cancel'} onClick={() => action.run('cancel', async () => (await api.setStatus(id, 'CANCELLED', 'Cancelled by customer'), reload()))}>
              Cancel order
            </Button>
          </div>
        )}
        <Problem>{action.error}</Problem>

        <ul className="bill-lines card">
          {order.items.map((i) => (
            <li key={i.name}>
              <DishPhoto dish={i.name} />
              <span>
                {i.quantity} × {i.name}
              </span>
              <span>{rupees(i.unit_price * i.quantity)}</span>
            </li>
          ))}
          <li className="bill-total">
            <span>{order.payment_state === 'PAID' ? 'Paid' : 'To pay'}</span>
            <span>{rupees(order.total)}</span>
          </li>
        </ul>
        <Ask orderId={id} />
      </div>
    </div>
  );
}

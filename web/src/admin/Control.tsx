import { CircleCheckBig } from 'lucide-react';
import { useState } from 'react';
import { api, type Delay, type Order } from '../api';
import { clock, day, isOpen, minutesSince, rupees, shortId, statusSince, STATUS_WORDS } from '../format';
import { useAction, useNow, usePoll } from '../hooks';
import { MapView } from '../Map';
import { Button, Empty, Problem } from '../ui';

const CAUSES: Record<string, string> = {
  AWAITING_PAYMENT: 'Customer has not paid',
  AWAITING_RESTAURANT: 'Waiting on the kitchen',
  AWAITING_RIDER: 'No rider yet',
  RIDER_TO_RESTAURANT: 'Rider is going to the kitchen',
  IN_TRANSIT: 'Rider is on the way',
  LOCATION_STALE: 'Rider signal lost',
  NONE: 'Order is finished',
  UNKNOWN: 'Not enough information',
};

function Row({ order, now }: { order: Order; now: number }) {
  const [delay, setDelay] = useState<Delay>();
  const { busy, error, run } = useAction();
  const open = isOpen(order.status);
  return (
    <tr>
      <td>
        <strong>{shortId(order.id)}</strong>
      </td>
      <td>
        {day(order.created_at)}, {clock(order.created_at)}
      </td>
      <td>{order.restaurant.name}</td>
      <td>
        <span className={`state state-${order.status}`}>{STATUS_WORDS[order.status]}</span>
        {open && <span className="hint"> {minutesSince(statusSince(order), now)} min</span>}
      </td>
      <td className="num">{rupees(order.total)}</td>
      <td className="cause">
        {delay ? (
          <span aria-live="polite">
            {CAUSES[delay.category] ?? delay.category}
            {delay.delayed != null && (delay.delayed ? `, late (limit ${delay.expected_minutes} min)` : ', on time')}
          </span>
        ) : (
          open && (
            <Button look="quiet" busy={!!busy} onClick={() => run('delay', async () => setDelay(await api.delay(order.id)))}>
              Check for delay
            </Button>
          )
        )}
        {error && <span className="problem">{error}</span>}
      </td>
    </tr>
  );
}

export function Control() {
  const areas = usePoll(api.surge, 4_000);
  const orders = usePoll(api.orders, 5_000);
  const now = useNow(15_000);
  const [openOnly, setOpenOnly] = useState(true);
  const shown = orders.data?.filter((o) => !openOnly || isOpen(o.status));
  const busy = areas.data?.filter((a) => a.surge) ?? [];
  const sum = (key: 'waiting_orders' | 'online_riders' | 'free_slots') => areas.data?.reduce((total, a) => total + a[key], 0) ?? '–';
  const tiles: [string, number | string][] = [
    ['Orders waiting for a rider', sum('waiting_orders')],
    ['Riders online', sum('online_riders')],
    ['Free places with riders', sum('free_slots')],
    ['Areas short of riders', areas.data ? busy.length : '–'],
  ];

  return (
    <>
      <h1 className="title">{busy.length ? 'More orders than riders' : 'Riders are keeping up'}</h1>
      <Problem>{areas.error ?? orders.error}</Problem>
      <dl className="tiles">
        {tiles.map(([words, value]) => (
          <div key={words}>
            <dt>{words}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
      <div className="control-areas">
        <div className="control-map">
          <MapView
            label="Demand by area"
            cells={areas.data?.map((a) => ({ id: `${a.lat},${a.lng}`, center: a, surge: a.surge, label: `${a.waiting_orders} waiting, ${a.free_slots} free places` }))}
            fitKey={String(!!areas.data?.length)}
          />
        </div>
        <div className="card scroll">
        <table>
          <caption>Areas with riders online or orders waiting</caption>
          <thead>
            <tr>
              <th>Area</th>
              <th className="num">Waiting</th>
              <th className="num">Riders</th>
              <th className="num">Free places</th>
            </tr>
          </thead>
          <tbody>
            {areas.data?.slice(0, 12).map((a) => (
              <tr key={`${a.lat},${a.lng}`} className={a.surge ? 'surge' : ''}>
                <td>
                  {a.lat.toFixed(2)}, {a.lng.toFixed(2)}
                  {a.surge && <strong> short of riders</strong>}
                </td>
                <td className="num">{a.waiting_orders}</td>
                <td className="num">{a.online_riders}</td>
                <td className="num">{a.free_slots}</td>
              </tr>
            ))}
            {areas.data?.length === 0 && (
              <tr>
                <td colSpan={4}>No riders online and nothing waiting.</td>
              </tr>
            )}
          </tbody>
        </table>
        </div>
      </div>
      <div className="board-top">
        <h2>Latest orders</h2>
        <label className="check">
          <input type="checkbox" checked={openOnly} onChange={(e) => setOpenOnly(e.target.checked)} />
          Only unfinished
        </label>
      </div>
      {shown?.length === 0 ? (
        <Empty icon={CircleCheckBig} title="No unfinished orders">Untick the box above to see finished ones.</Empty>
      ) : (
        <div className="card scroll">
          <table className="orders">
            <thead>
              <tr>
                <th>Order</th>
                <th>Placed</th>
                <th>Kitchen</th>
                <th>Now</th>
                <th className="num">Total</th>
                <th>Delay</th>
              </tr>
            </thead>
            <tbody>
              {shown?.map((o) => (
                <Row key={o.id + o.status} order={o} now={now} />
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}

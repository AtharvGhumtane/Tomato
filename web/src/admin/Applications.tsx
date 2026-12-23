import { UserRoundCheck } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { VEHICLE_WORDS } from '../account/RoleFields';
import { api, type Application, type RoleView } from '../api';
import { clock, day } from '../format';
import { useAction, usePoll } from '../hooks';
import { MapView } from '../Map';
import { Button, Empty, Problem } from '../ui';

const STATUSES: [RoleView['status'], string][] = [
  ['PENDING', 'Waiting'],
  ['APPROVED', 'Approved'],
  ['REJECTED', 'Rejected'],
];

function Card({ application: a, onChange }: { application: Application; onChange: () => Promise<void> }) {
  const [rejecting, setRejecting] = useState(false);
  const [reason, setReason] = useState('');
  const { busy, error, run } = useAction();
  const decide = (approve: boolean) => run(String(approve), async () => (await api.decide(a.id, approve, reason.trim() || undefined), onChange()));
  const reject = (e: FormEvent) => {
    e.preventDefault();
    void decide(false);
  };
  return (
    <li className="application card">
      <div>
        <p className="hint">
          {a.role === 'RIDER' ? 'Rider' : 'Restaurant'}, applied {day(a.applied_at)} at {clock(a.applied_at)}
        </p>
        <h2>{a.restaurant_name ?? a.name}</h2>
        <p>
          {a.restaurant_name && `${a.name}, `}
          {a.email}
        </p>
        {a.vehicle && <p>Rides a {VEHICLE_WORDS[a.vehicle].toLowerCase()}</p>}
        {a.reason && <p>Reason given: {a.reason}</p>}
        {a.status === 'PENDING' &&
          (rejecting ? (
            <form className="form" onSubmit={reject}>
              <label>
                What should they correct?
                <input value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} autoFocus required />
              </label>
              <div className="row">
                <Button busy={!!busy}>Reject</Button>
                <Button type="button" look="quiet" onClick={() => setRejecting(false)}>
                  Go back
                </Button>
              </div>
            </form>
          ) : (
            <div className="row">
              <Button busy={!!busy} onClick={() => decide(true)}>
                Approve
              </Button>
              <Button look="line" onClick={() => setRejecting(true)}>
                Reject
              </Button>
            </div>
          ))}
        <Problem>{error}</Problem>
      </div>
      {a.restaurant_name && a.lat !== null && a.lng !== null && (
        <div className="application-map">
          <MapView
            label={`Location of ${a.restaurant_name}`}
            center={{ lat: a.lat, lng: a.lng }}
            markers={[{ id: a.id, kind: 'kitchen', at: { lat: a.lat, lng: a.lng }, label: a.restaurant_name }]}
          />
        </div>
      )}
    </li>
  );
}

export function Applications() {
  const [status, setStatus] = useState<RoleView['status']>('PENDING');
  const { data, error, reload } = usePoll(() => api.applications(status), 10_000, status);
  const shown = data?.filter((a) => a.status === status); // The last list stays until the next one arrives
  return (
    <>
      <div className="board-top">
        <h1 className="title">Who wants to join</h1>
        <label>
          Show
          <select value={status} onChange={(e) => setStatus(e.target.value as RoleView['status'])}>
            {STATUSES.map(([value, words]) => (
              <option key={value} value={value}>
                {words}
              </option>
            ))}
          </select>
        </label>
      </div>
      <Problem>{error}</Problem>
      {data?.length === 0 && (
        <Empty icon={UserRoundCheck} title={status === 'PENDING' ? 'Nobody is waiting' : 'Nothing here yet'}>New restaurants and riders appear here by themselves.</Empty>
      )}
      <ul className="applications">
        {shown?.map((a) => (
          <Card key={a.id} application={a} onChange={reload} />
        ))}
      </ul>
    </>
  );
}

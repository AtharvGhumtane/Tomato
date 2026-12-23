import { useEffect, useState, type FormEvent, type ReactNode } from 'react';
import { Link } from 'react-router';
import { api, type JoinableRole } from '../api';
import { useAction, usePoll } from '../hooks';
import { useSession } from '../session';
import { Button, Problem } from '../ui';
import { newDraft, RoleFields, toRequest, type RoleDraft } from './RoleFields';

/** Shows its children once an admin has approved this restaurant or rider. The server enforces the same rule. */
export function Partner({ children }: { children: ReactNode }) {
  const [approved, setApproved] = useState(false);
  return approved ? children : <Waiting onApproved={() => setApproved(true)} />;
}

function Waiting({ onApproved }: { onApproved: () => void }) {
  const { data: profile, error, reload } = usePoll(api.me, 10_000);
  const role = profile?.roles.find((r) => r.role === profile.role);
  // If profiles cannot be loaded, approved people must still be able to work
  const pass = role?.status === 'APPROVED' || (!!error && !profile);
  useEffect(() => {
    if (pass) onApproved();
  }, [pass, onApproved]);
  if (!role || pass) return <p className="hint">Opening…</p>;

  const who = role.restaurant?.name ?? 'your rider account';
  if (role.status === 'PENDING') {
    return (
      <div className="waiting card">
        <h1 className="title">We are checking {who}</h1>
        <p>{role.role === 'RIDER' ? 'You can go online as soon as we approve you.' : 'You can add dishes and take orders as soon as we approve it.'} This page changes by itself.</p>
        <p>
          Hungry while you wait? <Link to="/profile">Order food with this same account</Link>
        </p>
      </div>
    );
  }
  return (
    <div className="waiting card">
      <h1 className="title">We could not approve {who}</h1>
      <p>{role.reason ? `Reason: ${role.reason}` : 'No reason was given.'}</p>
      <ApplyAgain
        first={{
          ...newDraft(role.role as JoinableRole),
          ...(role.vehicle && { vehicle: role.vehicle }),
          ...(role.restaurant && { restaurant: role.restaurant.name, at: { lat: role.restaurant.lat, lng: role.restaurant.lng } }),
        }}
        onSent={reload}
      />
    </div>
  );
}

function ApplyAgain({ first, onSent }: { first: RoleDraft; onSent: () => Promise<void> }) {
  const { signIn } = useSession();
  const [draft, setDraft] = useState(first);
  const { busy, error, run } = useAction(draft);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run('apply', async () => {
      signIn((await api.addRole(toRequest(draft))).token);
      await onSent();
    });
  };
  return (
    <form className="form" onSubmit={submit}>
      <h2>Correct your details and apply again</h2>
      <RoleFields draft={draft} onChange={setDraft} choices={[draft.role]} />
      <Button busy={!!busy}>Apply again</Button>
      <Problem>{error}</Problem>
    </form>
  );
}

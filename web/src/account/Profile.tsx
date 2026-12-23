import { LogOut } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { api, type JoinableRole, type Profile as ProfileData, type RoleView } from '../api';
import { day } from '../format';
import { useAction, usePoll } from '../hooks';
import { useSession } from '../session';
import { Avatar, Button, Problem } from '../ui';
import { newDraft, ROLE_WORDS, RoleFields, toRequest, VEHICLE_WORDS } from './RoleFields';

const STATUS_NOTE: Record<RoleView['status'], string> = { APPROVED: '', PENDING: 'Being checked', REJECTED: 'Not approved' };

function Roles({ profile }: { profile: ProfileData }) {
  const { signIn } = useSession();
  const navigate = useNavigate();
  const enter = (token: string) => {
    signIn(token);
    navigate('/');
  };
  const missing = (['CUSTOMER', 'RESTAURANT', 'RIDER'] as JoinableRole[]).filter((r) => !profile.roles.some((mine) => mine.role === r));
  const [adding, setAdding] = useState(false);
  const [draft, setDraft] = useState(newDraft());
  const { busy, error, run } = useAction(draft);
  const open = () => {
    setDraft(newDraft(missing[0]));
    setAdding(true);
  };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run('add', async () => enter((await api.addRole(toRequest(draft))).token));
  };

  return (
    <section className="card">
      <h2>What you do here</h2>
      <ul className="roles">
        {profile.roles.map((r) => (
          <li key={r.role}>
            <span>
              <strong>{ROLE_WORDS[r.role]}</strong>
              <span className="hint">{r.restaurant?.name ?? (r.vehicle && VEHICLE_WORDS[r.vehicle])}</span>
            </span>
            <span className="roles-state">{STATUS_NOTE[r.status]}</span>
            {r.role === profile.role ? (
              <span className="roles-now">Using now</span>
            ) : (
              <Button look="line" busy={busy === r.role} onClick={() => run(r.role, async () => enter((await api.switchRole(r.role)).token))}>
                Switch
              </Button>
            )}
          </li>
        ))}
      </ul>
      {profile.roles.length > 1 && <p className="hint">Each one keeps its own orders and history.</p>}
      {profile.email && missing.length > 0 && !adding && (
        <Button look="quiet" onClick={open}>
          Do something else here too
        </Button>
      )}
      {adding && (
        <form className="form" onSubmit={submit}>
          <RoleFields draft={draft} onChange={setDraft} choices={missing} />
          {missing.length === 1 && <p className="label">{ROLE_WORDS[missing[0]!]}</p>}
          <div className="row">
            <Button busy={busy === 'add'}>{draft.role === 'CUSTOMER' ? 'Start ordering' : 'Send application'}</Button>
            <Button type="button" look="quiet" onClick={() => setAdding(false)}>
              Not now
            </Button>
          </div>
        </form>
      )}
      <Problem>{error}</Problem>
    </section>
  );
}

function NameForm({ current, onSaved }: { current: string; onSaved: () => Promise<void> }) {
  const [name, setName] = useState(current);
  const { busy, error, run } = useAction();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run('name', async () => (await api.rename(name.trim()), onSaved()));
  };
  return (
    <form className="form" onSubmit={submit}>
      <label>
        Your name
        <span className="field-row">
          <input value={name} onChange={(e) => setName(e.target.value)} autoComplete="name" maxLength={80} required />
          <Button look="line" busy={!!busy} disabled={!name.trim() || name.trim() === current}>
            Save
          </Button>
        </span>
      </label>
      <Problem>{error}</Problem>
    </form>
  );
}

function PasswordForm() {
  const [open, setOpen] = useState(false);
  const [saved, setSaved] = useState(false);
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const { busy, error, run } = useAction();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run('password', async () => {
      await api.changePassword(current, next);
      setCurrent('');
      setNext('');
      setOpen(false);
      setSaved(true);
    });
  };
  if (!open) {
    return (
      <div className="row">
        <Button look="line" onClick={() => setOpen(true)}>
          Change password
        </Button>
        {saved && <p role="status">Your password is changed.</p>}
      </div>
    );
  }
  return (
    <form className="form" onSubmit={submit}>
      <label>
        Current password
        <input type="password" value={current} onChange={(e) => setCurrent(e.target.value)} autoComplete="current-password" required />
      </label>
      <label>
        New password
        <input type="password" value={next} onChange={(e) => setNext(e.target.value)} autoComplete="new-password" minLength={8} maxLength={72} aria-describedby="new-password-hint" required />
        <span className="hint" id="new-password-hint">
          At least 8 characters
        </span>
      </label>
      <div className="row">
        <Button busy={!!busy}>Save password</Button>
        <Button type="button" look="quiet" onClick={() => setOpen(false)}>
          Keep the old one
        </Button>
      </div>
      <Problem>{error}</Problem>
    </form>
  );
}

export function Profile() {
  const { signOut } = useSession();
  const navigate = useNavigate();
  const { data: profile, error, reload } = usePoll(api.me, 60_000);
  return (
    <div className="profile">
      <header className="card">
        <Avatar large name={profile?.name ?? ' '} />
        <h1 className="title">{profile?.name ?? 'Your profile'}</h1>
        {profile && (
          <p className="hint">
            {profile.email ? `${profile.email}, here since ${day(profile.member_since)}` : 'This is a shared account, so its details cannot be changed.'}
          </p>
        )}
        <Button
          look="line"
          onClick={() => {
            navigate('/');
            signOut();
          }}
        >
          <LogOut size={18} aria-hidden="true" /> Sign out
        </Button>
      </header>
      <Problem>{error}</Problem>
      {profile && <Roles key={profile.role} profile={profile} />}
      {profile?.email && (
        <section className="card">
          <h2>Your details</h2>
          <NameForm key={profile.name} current={profile.name} onSaved={reload} />
          {profile.has_password && <PasswordForm />}
          {profile.google_linked && <p className="hint">Google is linked to this account.</p>}
        </section>
      )}
    </div>
  );
}

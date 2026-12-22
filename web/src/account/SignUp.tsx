import { useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { api, type JoinableRole } from '../api';
import { useAction } from '../hooks';
import { useSession } from '../session';
import { Button, Problem } from '../ui';
import { Door } from './Door';
import { GoogleButton } from './Google';
import { newDraft, RoleFields, toRequest } from './RoleFields';

/** Links such as /signup?as=rider open the page with that role chosen. */
const ROLE_LINKS: Record<string, JoinableRole> = { restaurant: 'RESTAURANT', rider: 'RIDER' };

export function SignUp() {
  const { signIn } = useSession();
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [query] = useSearchParams();
  const [draft, setDraft] = useState(() => newDraft(ROLE_LINKS[query.get('as') ?? '']));
  const { busy, error, run } = useAction(draft);

  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run('form', async () => {
      const { token } = await api.signUp({ name: name.trim(), email: email.trim(), password, ...toRequest(draft) });
      signIn(token);
    });
  };

  return (
    <Door>
      <section>
        <form className="form" onSubmit={submit}>
          <h2>Create an account</h2>
          <RoleFields draft={draft} onChange={setDraft} />
          <label>
            Your name
            <input value={name} onChange={(e) => setName(e.target.value)} autoComplete="name" maxLength={80} required />
          </label>
          <label>
            Email
            <input type="email" value={email} onChange={(e) => setEmail(e.target.value)} autoComplete="email" maxLength={254} required />
          </label>
          <label>
            Password
            <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="new-password" minLength={8} maxLength={72} aria-describedby="password-hint" required />
            <span className="hint" id="password-hint">
              At least 8 characters
            </span>
          </label>
          <Button busy={!!busy}>{busy ? 'Creating your account…' : 'Create account'}</Button>
          <Problem>{error}</Problem>
        </form>
        <GoogleButton />
        <p className="door-switch">
          Already have an account? <Link to="/">Sign in</Link>
        </p>
      </section>
    </Door>
  );
}

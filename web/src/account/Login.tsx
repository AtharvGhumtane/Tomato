import { useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { api } from '../api';
import { useAction } from '../hooks';
import { useSession } from '../session';
import { Button, Problem } from '../ui';
import { Door } from './Door';
import { GoogleButton } from './Google';

const DEMO = [
  ['demo-customer', 'Order food'],
  ['demo-restaurant', 'Run the kitchens'],
  ['demo-rider', 'Deliver orders'],
] as const;

const GOOGLE_PROBLEMS: Record<string, string> = {
  failed: 'Google sign-in did not work. Try again.',
  cancelled: 'Google sign-in was cancelled.',
};

export function Login() {
  const { signIn } = useSession();
  const { busy, error, run } = useAction();
  const [query] = useSearchParams();
  const [login, setLogin] = useState('');
  const [password, setPassword] = useState('');
  const enter = (name: string, l: string, p: string) => run(name, async () => signIn((await api.login(l, p)).token));

  const submit = (e: FormEvent) => {
    e.preventDefault();
    void enter('form', login.trim(), password);
  };

  return (
    <Door>
      <section>
        <form className="form" onSubmit={submit}>
          <h2>Sign in</h2>
          <label>
            Email
            <input value={login} onChange={(e) => setLogin(e.target.value)} autoComplete="username" autoCapitalize="none" inputMode="email" required />
          </label>
          <label>
            Password
            <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required />
          </label>
          <Button busy={busy === 'form'}>Sign in</Button>
          <Problem>{error ?? GOOGLE_PROBLEMS[query.get('google') ?? '']}</Problem>
        </form>
        <GoogleButton />
        <p className="door-switch">
          New here? <Link to="/signup">Create an account</Link>
        </p>
      </section>
      <section aria-labelledby="demo">
        <h2 id="demo">Or look around with a demo account</h2>
        <ul className="demo">
          {DEMO.map(([account, does]) => (
            <li key={account}>
              <button onClick={() => enter(account, account, 'demo1234')} disabled={!!busy}>
                <strong>{does}</strong>
                <span>{account}</span>
              </button>
            </li>
          ))}
        </ul>
        <p className="hint">Open each one in its own browser tab to see an order move between them.</p>
      </section>
    </Door>
  );
}

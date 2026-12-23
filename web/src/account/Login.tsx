import { useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { api } from '../api';
import { useAction } from '../hooks';
import { useSession } from '../session';
import { Button, Problem } from '../ui';
import { Door } from './Door';
import { GoogleButton } from './Google';
import { Welcome } from './Welcome';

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

  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run('form', async () => signIn((await api.login(login.trim(), password)).token));
  };

  return (
    <Door below={<Welcome />}>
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
        <nav className="door-partners" aria-label="Work with us">
          <Link to="/signup?as=restaurant">Add your restaurant</Link>
          <Link to="/signup?as=rider">Deliver with us</Link>
        </nav>
      </section>
    </Door>
  );
}

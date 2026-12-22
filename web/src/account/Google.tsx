import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { api, type GoogleResult } from '../api';
import { useAction } from '../hooks';
import { useSession } from '../session';
import { Button, Problem } from '../ui';
import { Door } from './Door';
import { newDraft, RoleFields, toRequest } from './RoleFields';

/** Shown only when the server has Google keys. */
export function GoogleButton() {
  const [enabled, setEnabled] = useState(false);
  useEffect(() => {
    api.googleStatus().then((s) => setEnabled(s.enabled), () => undefined);
  }, []);
  if (!enabled) return null;
  return (
    <a className="btn btn-line google" href="/api/auth/google/start">
      <svg viewBox="0 0 48 48" width="20" height="20" aria-hidden="true">
        <path fill="#EA4335" d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z" />
        <path fill="#4285F4" d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z" />
        <path fill="#FBBC05" d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z" />
        <path fill="#34A853" d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z" />
      </svg>
      Continue with Google
    </a>
  );
}

/** Google sends people back here. Known people go straight in; others pick a role or prove an existing account is theirs. */
export function GoogleFinish() {
  const { signIn } = useSession();
  const [result, setResult] = useState<GoogleResult>();
  const [name, setName] = useState('');
  const [password, setPassword] = useState('');
  const [draft, setDraft] = useState(newDraft());
  const { busy, error, run } = useAction(draft);
  const started = useRef(false);

  const finish = (body: () => Parameters<typeof api.googleFinish>[0]) =>
    run('finish', async () => {
      const next = await api.googleFinish(body());
      if (next.session) return signIn(next.session.token);
      setResult(next);
      setName(next.name);
    });

  useEffect(() => {
    if (started.current) return; // The login code works once
    started.current = true;
    void finish(() => ({}));
    // eslint-disable-next-line
  }, []);

  const submit = (e: FormEvent) => {
    e.preventDefault();
    void finish(() => (result!.next === 'LINK' ? { password } : { name: name.trim(), role: toRequest(draft) }));
  };

  return (
    <Door>
      <section>
        {!result && !error && <p className="hint">Signing you in…</p>}
        {result && (
          <form className="form" onSubmit={submit}>
            {result.next === 'LINK' ? (
              <>
                <h2>You already have an account</h2>
                <p>
                  Enter the password for <strong>{result.email}</strong> once. After that, Google signs you in to the same account.
                </p>
                <label>
                  Password
                  <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required />
                </label>
              </>
            ) : (
              <>
                <h2>Welcome</h2>
                <p>
                  Your account will use <strong>{result.email}</strong>.
                </p>
                <RoleFields draft={draft} onChange={setDraft} />
                <label>
                  Your name
                  <input value={name} onChange={(e) => setName(e.target.value)} autoComplete="name" maxLength={80} required />
                </label>
              </>
            )}
            <Button busy={!!busy}>{result.next === 'LINK' ? 'Link and sign in' : 'Create account'}</Button>
          </form>
        )}
        <Problem>{error}</Problem>
        <p className="door-switch">
          <Link to="/">Back to sign in</Link>
        </p>
      </section>
    </Door>
  );
}

import { useEffect, type ButtonHTMLAttributes, type ReactNode } from 'react';
import { NavLink, useLocation } from 'react-router';
import { useSession } from './session';

export function Shell({ links = [], children, wide }: { links?: [string, string][]; children: ReactNode; wide?: boolean }) {
  const { signOut } = useSession();
  const { pathname } = useLocation();
  useEffect(() => {
    window.scrollTo(0, 0);
  }, [pathname]);
  return (
    <div className={wide ? 'wide' : undefined}>
      <header className="bar">
        <NavLink to="/" className="wordmark">
          Tomato Live
        </NavLink>
        <nav aria-label="Main">
          {links.map(([to, label]) => (
            <NavLink key={to} to={to} end>
              {label}
            </NavLink>
          ))}
          <button onClick={signOut}>Sign out</button>
        </nav>
      </header>
      <main className="page">{children}</main>
    </div>
  );
}

export function Button({
  busy,
  look = 'solid',
  children,
  ...rest
}: ButtonHTMLAttributes<HTMLButtonElement> & { busy?: boolean; look?: 'solid' | 'line' | 'quiet' }) {
  return (
    <button {...rest} className={`btn btn-${look} ${rest.className ?? ''}`} disabled={busy || rest.disabled} aria-busy={busy}>
      {children}
    </button>
  );
}

export const Problem = ({ children }: { children?: ReactNode }) =>
  children ? (
    <p className="problem" role="alert">
      {children}
    </p>
  ) : null;

export const Empty = ({ title, children }: { title: string; children?: ReactNode }) => (
  <div className="empty">
    <h2>{title}</h2>
    <p>{children}</p>
  </div>
);

/** The square-and-dot mark used on food packaging in India. */
export const DietMark = ({ vegetarian }: { vegetarian: boolean }) => (
  <span className={vegetarian ? 'diet' : 'diet diet-meat'} role="img" aria-label={vegetarian ? 'Vegetarian' : 'Not vegetarian'} />
);

const SIGNS: Record<string, string> = {
  restaurant_demo: 'sign-tiffin',
  restaurant_dosa: 'sign-dosa',
  restaurant_biryani: 'sign-biryani',
  restaurant_chaat: 'sign-chaat',
};

/** Each kitchen has its own painted board: one typeface, different widths and paint. */
export const Sign = ({ id, name, as: Tag = 'span', line }: { id: string; name: string; as?: 'h1' | 'h2' | 'span'; line?: string }) => (
  <span className={`sign ${SIGNS[id] ?? ''}`}>
    <Tag className="sign-name">{name}</Tag>
    {line && <span className="sign-line">{line}</span>}
  </span>
);

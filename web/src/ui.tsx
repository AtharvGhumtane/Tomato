import { useEffect, useState, type ButtonHTMLAttributes, type ReactNode } from 'react';
import { NavLink, useLocation } from 'react-router';
import type { Point } from './api';

export function Shell({ links = [], children, wide }: { links?: [string, string][]; children: ReactNode; wide?: boolean }) {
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
          <NavLink to="/profile">Profile</NavLink>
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

export function LocateButton({ onFound }: { onFound: (point: Point) => void }) {
  const [note, setNote] = useState<string>();
  const locate = () => {
    setNote('Finding you…');
    navigator.geolocation.getCurrentPosition(
      ({ coords }) => {
        onFound({ lat: coords.latitude, lng: coords.longitude });
        setNote(undefined);
      },
      () => setNote('Your location is not available. Place the pin on the map instead.'),
      { timeout: 8000 },
    );
  };
  return (
    <>
      <Button type="button" look="line" onClick={locate}>
        Use my location
      </Button>
      {note && <p className="hint">{note}</p>}
    </>
  );
}

export const Rating = ({ value, count }: { value: number | null; count: number }) =>
  value === null ? null : (
    <span className="rating">
      <span aria-hidden="true">★</span> {value.toFixed(1)} from {count} {count === 1 ? 'review' : 'reviews'}
    </span>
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

const PAINTS = ['sign-lime', 'sign-rose', 'sign-indigo', 'sign-clay'];

/** Kitchens that join later get one of four paints. It depends only on the id, so it never changes. */
const paintFor = (id: string) => PAINTS[[...id].reduce((sum, c) => (sum * 31 + c.charCodeAt(0)) % 9973, 7) % PAINTS.length];

/** Each kitchen has its own painted board: one typeface, different widths and paint. */
export const Sign = ({ id, name, as: Tag = 'span', line }: { id: string; name: string; as?: 'h1' | 'h2' | 'span'; line?: string }) => (
  <span className={`sign ${SIGNS[id] ?? paintFor(id)} ${name.length > 20 ? 'sign-long' : ''}`}>
    <Tag className="sign-name">{name}</Tag>
    {line && <span className="sign-line">{line}</span>}
  </span>
);

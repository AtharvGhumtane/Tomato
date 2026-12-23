import { LocateFixed, Star, UserRound, type LucideIcon } from 'lucide-react';
import { useEffect, useState, type ButtonHTMLAttributes, type ReactNode } from 'react';
import { NavLink, useLocation } from 'react-router';
import type { Point } from './api';

export const Logo = () => (
  <span className="logo">
    <svg viewBox="0 0 32 32" width="30" height="30" aria-hidden="true">
      <ellipse cx="16" cy="18.5" rx="13" ry="11.5" fill="var(--tomato)" />
      <path d="M16 3v6M16 10l-8-3 4 5-3 3 7-2 7 2-3-3 4-5z" fill="var(--leaf)" stroke="var(--leaf)" strokeWidth="2" strokeLinejoin="round" />
    </svg>
    Tomato <span className="logo-live">Live</span>
  </span>
);

export type Tab = [to: string, label: string, icon: LucideIcon];

/** On a phone the tabs move to the bottom of the screen. */
export function Shell({ tabs, extra, children, wide }: { tabs: Tab[]; extra?: ReactNode; children: ReactNode; wide?: boolean }) {
  const { pathname } = useLocation();
  useEffect(() => {
    window.scrollTo(0, 0);
  }, [pathname]);
  return (
    <div className={wide ? 'shell wide' : 'shell'}>
      <header className="bar">
        <div className="bar-in">
          <NavLink to="/" className="bar-home" aria-label="Tomato Live, home">
            <Logo />
          </NavLink>
          <nav aria-label="Main">
            {[...tabs, ['/profile', 'Profile', UserRound] as Tab].map(([to, label, Icon]) => (
              <NavLink key={to} to={to} end>
                <Icon size={20} aria-hidden="true" />
                {label}
              </NavLink>
            ))}
          </nav>
          {extra}
        </div>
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

export const Empty = ({ title, icon: Icon, children }: { title: string; icon?: LucideIcon; children?: ReactNode }) => (
  <div className="empty">
    {Icon && (
      <span className="empty-icon">
        <Icon size={34} aria-hidden="true" />
      </span>
    )}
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
        <LocateFixed size={18} aria-hidden="true" />
        Use my location
      </Button>
      {note && <p className="hint">{note}</p>}
    </>
  );
}

/** Kitchens without a review yet are marked as new when `orNew` is set. */
export const Rating = ({ value, count, orNew }: { value: number | null; count: number; orNew?: boolean }) =>
  value === null ? (
    orNew ? <span className="badge badge-new">New</span> : null
  ) : (
    <span className="rating">
      <span className="badge">
        <Star size={13} fill="currentColor" aria-hidden="true" /> {value.toFixed(1)}
      </span>{' '}
      from {count} {count === 1 ? 'review' : 'reviews'}
    </span>
  );

/** The square-and-dot mark used on food packaging in India. */
export const DietMark = ({ vegetarian }: { vegetarian: boolean }) => (
  <span className={vegetarian ? 'diet' : 'diet diet-meat'} role="img" aria-label={vegetarian ? 'Vegetarian' : 'Not vegetarian'} />
);

/** A person's first letter in a circle. */
export const Avatar = ({ name, large }: { name: string; large?: boolean }) => (
  <span className={large ? 'avatar avatar-large' : 'avatar'} aria-hidden="true">
    {name.trim().charAt(0).toUpperCase()}
  </span>
);

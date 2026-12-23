import type { ReactNode } from 'react';
import { Link } from 'react-router';
import { Logo } from '../ui';

/** The page people see before they are signed in: a photo of food behind the form in `children`, then `below`. */
export const Door = ({ children, below }: { children: ReactNode; below?: ReactNode }) => (
  <main className="door">
    <div className="door-hero">
      <img className="door-photo" src="/food/hero.webp" alt="" />
      <div className="door-in">
        <div className="door-words">
          <Link to="/" className="door-home" aria-label="Tomato Live, sign in">
            <Logo />
          </Link>
          <h1>Order it. Watch it ride to your door.</h1>
          <p>Biryani, dosa, chaat and tiffins from kitchens near you, with your rider live on the map.</p>
        </div>
        <div className="door-form">{children}</div>
      </div>
    </div>
    {below}
  </main>
);

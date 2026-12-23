import { ArrowUpRight, Bike, ChefHat, ShoppingBag, UserRoundCheck, type LucideIcon } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { api } from '../api';
import { useSession } from '../session';
import { Empty, Logo } from '../ui';

/** Public demo logins, also listed in the README. The admin one can look but not change anything. */
const VISITS: { as: string; login: string; title: string; words: string; icon: LucideIcon }[] = [
  { as: 'customer', login: 'demo-customer', title: 'Customer', words: 'Order food, follow the rider and ask where it is.', icon: ShoppingBag },
  { as: 'restaurant', login: 'demo-restaurant', title: 'Restaurant', words: 'Accept orders, cook them and edit the menu.', icon: ChefHat },
  { as: 'rider', login: 'demo-rider', title: 'Rider', words: 'Take offers within 30 seconds and deliver.', icon: Bike },
  { as: 'admin', login: 'demo-reviewer', title: 'Admin', words: 'Watch every order and area. View-only.', icon: UserRoundCheck },
];

const STEPS: [who: string, what: string][] = [
  ['Rider', 'Press “Go online”. The test ride drives by itself, so you need no GPS.'],
  ['Customer', 'Choose a kitchen, add a dish, open the basket and pay. No money is taken.'],
  ['Restaurant', 'Press “Start cooking”, then “Food is ready”.'],
  ['Rider', 'Accept the delivery before the 30 seconds run out. Press “I have the food” at the kitchen.'],
  ['Customer', 'Watch the rider move on the map, and ask “Where is my order?”.'],
  ['Rider', 'Press “Delivered” at the door. The customer can now leave a review.'],
  ['Admin', 'See the order in the list, the riders by area and who wants to join.'],
];

const REPO = 'https://github.com/AtharvGhumtane/Tomato';

export const Tour = () => (
  <main className="tour">
    <Link to="/" className="door-home" aria-label="Tomato Live, home">
      <Logo />
    </Link>
    <h1 className="title">See one order from every side</h1>
    <p className="tour-lead">Open each role in its own tab and follow the steps below. You don't need to sign in, and it takes about two minutes.</p>
    <ul className="tour-roles">
      {VISITS.map(({ as, title, words, icon: Icon }) => (
        <li key={as}>
          {/* A new tab without an opener starts signed out, so the roles do not replace each other */}
          <a href={`/tour/${as}`} target="_blank" rel="noopener" className="tour-role card">
            <Icon size={30} aria-hidden="true" />
            <strong>{title}</strong>
            <span>{words}</span>
            <span className="tour-go">
              Open <ArrowUpRight size={18} aria-hidden="true" />
            </span>
          </a>
        </li>
      ))}
    </ul>
    <h2 className="heading">What to do</h2>
    <ol className="tour-steps">
      {STEPS.map(([who, what], i) => (
        <li key={what}>
          <span className="tour-number" aria-hidden="true">
            {i + 1}
          </span>
          <p>
            <strong>{who}</strong>
            {what}
          </p>
        </li>
      ))}
    </ol>
    <p className="notice">
      Everyone on this tour shares these accounts, so you may see someone else's order. Orders left unfinished close after 30 minutes. The names, past orders and reviews that were here
      at the start are made up.
    </p>
    <nav className="tour-links" aria-label="Read more">
      <a href="/docs">API docs</a>
      <a href={`${REPO}/blob/main/ARCHITECTURE.md`}>Architecture</a>
      <a href={REPO}>Code on GitHub</a>
    </nav>
  </main>
);

/** Signs this tab in as one of the demo roles and opens its first page. */
export function TourEntry() {
  const { role } = useParams();
  const visit = VISITS.find((v) => v.as === role);
  const { signIn } = useSession();
  const navigate = useNavigate();
  const [failed, setFailed] = useState(!visit);

  useEffect(() => {
    if (!visit) return;
    let current = true;
    api.login(visit.login, 'demo1234').then(
      ({ token }) => {
        if (!current) return;
        signIn(token);
        void navigate('/', { replace: true });
      },
      () => current && setFailed(true),
    );
    return () => void (current = false);
    // eslint-disable-next-line
  }, [visit]);

  return failed ? (
    <Empty title="This demo login did not open">
      It may be turned off on this server. <Link to="/tour">Back to the tour</Link>
    </Empty>
  ) : (
    <p className="tour-wait" role="status">
      Opening the {visit!.title.toLowerCase()} page…
    </p>
  );
}

import { ArrowRight, Bike } from 'lucide-react';
import { Link } from 'react-router';
import { DishPhoto } from '../photos';
import { Logo } from '../ui';

const DISHES = ['Chicken biryani', 'Masala dosa', 'Vada pav', 'Thali', 'Paneer tikka', 'Pav bhaji', 'Idli', 'Filter coffee'];

/** What a visitor sees below the sign-in form. */
export const Welcome = () => (
  <div className="welcome">
    <section>
      <h2>Tonight, maybe</h2>
      <ul className="cravings">
        {DISHES.map((dish) => (
          <li key={dish} className="craving">
            <DishPhoto dish={dish} />
            {dish}
          </li>
        ))}
      </ul>
    </section>
    <section className="partner-cards">
      <Link to="/signup?as=restaurant" className="partner-card partner-kitchen">
        <img src="/food/kitchen.webp" alt="" loading="lazy" />
        <span>
          <strong>Add your restaurant</strong>
          <span>Put up your menu, take orders and see them picked up, all on one screen.</span>
          <span className="partner-go">
            Join as a kitchen <ArrowRight size={18} aria-hidden="true" />
          </span>
        </span>
      </Link>
      <Link to="/signup?as=rider" className="partner-card partner-rider">
        <svg viewBox="0 0 600 340" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
          <path className="street-line" d="M-20 60H620M-20 150H620M-20 262H620M90-20V360M215-20V360M368-20V360M500-20V360M-20 330 330-20" />
          <path className="ride-line" d="M-20 150H215V60H500" />
          <circle cx="500" cy="60" r="11" />
        </svg>
        <Bike className="partner-bike" size={46} aria-hidden="true" />
        <span>
          <strong>Deliver with us</strong>
          <span>Go online when it suits you. Nearby orders come to your phone, two at a time when they are on the same way.</span>
          <span className="partner-go">
            Join as a rider <ArrowRight size={18} aria-hidden="true" />
          </span>
        </span>
      </Link>
    </section>
    <footer className="foot">
      <Logo />
      <a href="/food/credits.html">Photo credits</a>
    </footer>
  </div>
);

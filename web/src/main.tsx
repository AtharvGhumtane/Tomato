import '@fontsource-variable/figtree';
import { Bike, ChefHat, ClipboardList, MessageSquareText, ReceiptText, ShoppingBag, SquareMenu, Store, UserRoundCheck } from 'lucide-react';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Link, Navigate, Route, Routes, useLocation } from 'react-router';
import { GoogleFinish } from './account/Google';
import { Login } from './account/Login';
import { Partner } from './account/Partner';
import { Profile } from './account/Profile';
import { SignUp } from './account/SignUp';
import { Tour, TourEntry } from './account/Tour';
import { Applications } from './admin/Applications';
import { Control } from './admin/Control';
import { Moderation } from './admin/Moderation';
import { BasketProvider, useBasket } from './basket';
import { Checkout } from './customer/Checkout';
import { Home } from './customer/Home';
import { Menu } from './customer/Menu';
import { Orders } from './customer/Orders';
import { Track } from './customer/Track';
import { Board } from './kitchen/Board';
import { MenuEditor } from './kitchen/MenuEditor';
import { Ride } from './rider/Ride';
import { SessionProvider, useSession } from './session';
import './styles/base.css';
import './styles/door.css';
import './styles/customer.css';
import './styles/work.css';
import { Shell } from './ui';

function BasketLink() {
  const { count } = useBasket();
  return count ? (
    <Link to="/checkout" className="bar-basket" aria-label={`Basket, ${count} ${count === 1 ? 'dish' : 'dishes'}`}>
      <ShoppingBag size={20} aria-hidden="true" />
      {count}
    </Link>
  ) : null;
}

function App() {
  const { user } = useSession();
  const { pathname } = useLocation();
  if (/^\/tour(\/|$)/.test(pathname)) {
    return (
      <Routes>
        <Route path="/tour" element={<Tour />} />
        <Route path="/tour/:role" element={<TourEntry />} />
        <Route path="*" element={<Navigate to="/tour" replace />} />
      </Routes>
    );
  }
  switch (user?.role) {
    case undefined:
      return (
        <Routes>
          <Route path="/signup" element={<SignUp />} />
          <Route path="/login/google" element={<GoogleFinish />} />
          <Route path="*" element={<Login />} />
        </Routes>
      );
    case 'CUSTOMER':
      return (
        <BasketProvider key={user!.id}>
          <Shell tabs={[['/', 'Kitchens', Store], ['/orders', 'Orders', ReceiptText]]} extra={<BasketLink />}>
            <Routes>
              <Route path="/" element={<Home />} />
              <Route path="/kitchen/:id" element={<Menu />} />
              <Route path="/checkout" element={<Checkout />} />
              <Route path="/orders" element={<Orders />} />
              <Route path="/orders/:id" element={<Track />} />
              <Route path="/profile" element={<Profile />} />
              <Route path="*" element={<Navigate to="/" replace />} />
            </Routes>
          </Shell>
        </BasketProvider>
      );
    case 'RESTAURANT':
      return (
        <Shell wide tabs={[['/', 'Orders', ChefHat], ['/menu', 'Menu', SquareMenu]]} key={user!.id}>
          <Routes>
            <Route path="/" element={<Partner><Board /></Partner>} />
            <Route path="/menu" element={<Partner><MenuEditor /></Partner>} />
            <Route path="/profile" element={<Profile />} />
            <Route path="*" element={<Navigate to="/" replace />} />
          </Routes>
        </Shell>
      );
    case 'RIDER':
      return (
        <Shell tabs={[['/', 'Deliveries', Bike]]} key={user!.id}>
          <Routes>
            <Route path="/" element={<Partner><Ride /></Partner>} />
            <Route path="/profile" element={<Profile />} />
            <Route path="*" element={<Navigate to="/" replace />} />
          </Routes>
        </Shell>
      );
    case 'ADMIN':
      return (
        <Shell wide tabs={[['/', 'Orders', ClipboardList], ['/approvals', 'Approvals', UserRoundCheck], ['/reviews', 'Reviews', MessageSquareText]]}>
          {user!.readOnly && <p className="notice board-notice">You are looking around in view-only mode. Buttons that change something will be refused.</p>}
          <Routes>
            <Route path="/" element={<Control />} />
            <Route path="/approvals" element={<Applications />} />
            <Route path="/reviews" element={<Moderation />} />
            <Route path="/profile" element={<Profile />} />
            <Route path="*" element={<Navigate to="/" replace />} />
          </Routes>
        </Shell>
      );
  }
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <SessionProvider>
      <BrowserRouter>
        <App />
      </BrowserRouter>
    </SessionProvider>
  </StrictMode>,
);

import '@fontsource-variable/archivo/wdth.css';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router';
import { GoogleFinish } from './account/Google';
import { Login } from './account/Login';
import { Partner } from './account/Partner';
import { Profile } from './account/Profile';
import { SignUp } from './account/SignUp';
import { Applications } from './admin/Applications';
import { Control } from './admin/Control';
import { Moderation } from './admin/Moderation';
import { BasketProvider } from './basket';
import { Checkout } from './customer/Checkout';
import { Home } from './customer/Home';
import { Menu } from './customer/Menu';
import { Orders } from './customer/Orders';
import { Track } from './customer/Track';
import { Board } from './kitchen/Board';
import { MenuEditor } from './kitchen/MenuEditor';
import { Ride } from './rider/Ride';
import { SessionProvider, useSession } from './session';
import './styles.css';
import { Shell } from './ui';

function App() {
  const { user } = useSession();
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
          <Shell links={[['/', 'Kitchens'], ['/orders', 'Orders']]}>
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
        <Shell wide links={[['/', 'Orders'], ['/menu', 'Menu']]} key={user!.id}>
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
        <Shell links={[['/', 'Deliveries']]} key={user!.id}>
          <Routes>
            <Route path="/" element={<Partner><Ride /></Partner>} />
            <Route path="/profile" element={<Profile />} />
            <Route path="*" element={<Navigate to="/" replace />} />
          </Routes>
        </Shell>
      );
    case 'ADMIN':
      return (
        <Shell wide links={[['/', 'Orders'], ['/approvals', 'Approvals'], ['/reviews', 'Reviews']]}>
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

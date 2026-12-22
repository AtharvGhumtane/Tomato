import '@fontsource-variable/archivo/wdth.css';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router';
import { Control } from './admin/Control';
import { BasketProvider } from './basket';
import { Checkout } from './customer/Checkout';
import { Home } from './customer/Home';
import { Menu } from './customer/Menu';
import { Orders } from './customer/Orders';
import { Track } from './customer/Track';
import { Board } from './kitchen/Board';
import { Login } from './Login';
import { Ride } from './rider/Ride';
import { SessionProvider, useSession } from './session';
import './styles.css';
import { Shell } from './ui';

function App() {
  const { user } = useSession();
  switch (user?.role) {
    case undefined:
      return <Login />;
    case 'CUSTOMER':
      return (
        <BasketProvider>
          <Shell links={[['/', 'Kitchens'], ['/orders', 'Orders']]}>
            <Routes>
              <Route path="/" element={<Home />} />
              <Route path="/kitchen/:id" element={<Menu />} />
              <Route path="/checkout" element={<Checkout />} />
              <Route path="/orders" element={<Orders />} />
              <Route path="/orders/:id" element={<Track />} />
              <Route path="*" element={<Navigate to="/" replace />} />
            </Routes>
          </Shell>
        </BasketProvider>
      );
    case 'RESTAURANT':
      return <Shell wide><Board /></Shell>;
    case 'RIDER':
      return <Shell><Ride /></Shell>;
    case 'ADMIN':
      return <Shell wide><Control /></Shell>;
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

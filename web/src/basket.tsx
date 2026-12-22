import { createContext, useContext, type ReactNode } from 'react';
import type { MenuItem, Point, Restaurant } from './api';
import { useStored } from './hooks';
import { useSession } from './session';

export type Line = { name: string; price: number; quantity: number };
type Contents = { restaurantId: string; lines: Line[] };
type Basket = Contents & {
  total: number;
  count: number;
  address: Point;
  setAddress: (p: Point) => void;
  quantityOf: (restaurantId: string, name: string) => number;
  change: (restaurantId: string, item: MenuItem, by: number) => void;
  /** Takes over prices the kitchen has changed since the dish was added. */
  reprice: (kitchen: Restaurant) => void;
  remove: (names: string[]) => void;
  clear: () => void;
};

const EMPTY: Contents = { restaurantId: '', lines: [] };
const BasketContext = createContext<Basket | null>(null);

export function BasketProvider({ children }: { children: ReactNode }) {
  const me = useSession().user!.id; // People who share a browser do not share a basket or address
  const [contents, setContents] = useStored<Contents>(`tomato.basket.${me}`, EMPTY);
  const [address, setAddress] = useStored<Point>(`tomato.address.${me}`, { lat: 19.0785, lng: 72.8795 });

  const change = (restaurantId: string, item: MenuItem, by: number) =>
    setContents((now) => {
      const lines = now.restaurantId === restaurantId ? now.lines : [];
      const old = lines.find((l) => l.name === item.name);
      const quantity = Math.min(20, (old?.quantity ?? 0) + by);
      const next = old
        ? lines.map((l) => (l === old ? { ...l, quantity } : l)).filter((l) => l.quantity > 0)
        : [...lines, { name: item.name, price: item.price, quantity }];
      return { restaurantId, lines: next };
    });

  const reprice = (kitchen: Restaurant) =>
    setContents((now) => {
      const price = (l: Line) => kitchen.menu.find((m) => m.name === l.name)?.price ?? l.price;
      if (now.restaurantId !== kitchen.id || now.lines.every((l) => price(l) === l.price)) return now;
      return { ...now, lines: now.lines.map((l) => ({ ...l, price: price(l) })) };
    });

  return (
    <BasketContext
      value={{
        ...contents,
        total: contents.lines.reduce((sum, l) => sum + l.price * l.quantity, 0),
        count: contents.lines.reduce((sum, l) => sum + l.quantity, 0),
        address,
        setAddress,
        quantityOf: (restaurantId, name) =>
          contents.restaurantId === restaurantId ? (contents.lines.find((l) => l.name === name)?.quantity ?? 0) : 0,
        change,
        reprice,
        remove: (names) => setContents((now) => ({ ...now, lines: now.lines.filter((l) => !names.includes(l.name)) })),
        clear: () => setContents(EMPTY),
      }}
    >
      {children}
    </BasketContext>
  );
}

export const useBasket = () => useContext(BasketContext)!;

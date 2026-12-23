import { CookingPot } from 'lucide-react';
import type { Restaurant } from './api';

/** Which photo in public/food suits a dish, by the words in its name.
 *  More specific words come first. A dish that may be vegetarian must never get a photo of meat. */
const PHOTOS: [RegExp, string][] = [
  [/mutton.*biryani/, 'mutton-biryani'],
  [/chicken.*biryani/, 'biryani'],
  [/biryani|pulao/, 'veg-biryani'],
  [/egg.*dosa/, 'egg-dosa'],
  [/masala.*dosa/, 'masala-dosa'],
  [/dosa/, 'dosa'],
  [/idli/, 'idli'],
  [/vada ?pav/, 'vada-pav'],
  [/pav ?bhaji/, 'pav-bhaji'],
  [/vada/, 'medu-vada'],
  [/sev|bhel|chaat/, 'sev-puri'],
  [/(dahi|pani) ?puri/, 'dahi-puri'],
  [/ragda|pattice|tikki|misal/, 'ragda'],
  [/samosa/, 'samosa'],
  [/(seekh|mutton|chicken).*(kebab|kabab)/, 'kebab'],
  [/paneer tikka/, 'paneer-tikka'],
  [/butter chicken|chicken makhani/, 'butter-chicken'],
  [/sunday tiffin|(chicken|mutton).*(curry|masala|korma)/, 'chicken-curry'],
  [/khichdi|light tiffin/, 'khichdi'],
  [/thali|tiffin|meal/, 'thali'],
  [/roti|naan|chapati|paratha/, 'roti'],
  [/phirni|kheer|rabdi/, 'phirni'],
  [/solkadhi/, 'solkadhi'],
  [/coffee/, 'coffee'],
];

export function photoFor(dish: string): string | undefined {
  const name = dish.toLowerCase();
  return PHOTOS.find(([words]) => words.test(name))?.[1];
}

/** The first dish with a photo stands for the whole kitchen. */
export const coverDish = (kitchen: Pick<Restaurant, 'menu'>) => kitchen.menu.find((m) => photoFor(m.name))?.name ?? '';

/** A photo of this kind of dish, or a plain plate when there is none. Decorative: the name is always beside it. */
export function DishPhoto({ dish, className = '', eager }: { dish: string; className?: string; eager?: boolean }) {
  const photo = photoFor(dish);
  return (
    <span className={`photo ${className}`}>
      {photo ? <img src={`/food/${photo}.webp`} alt="" loading={eager ? 'eager' : 'lazy'} /> : <CookingPot aria-hidden="true" />}
    </span>
  );
}

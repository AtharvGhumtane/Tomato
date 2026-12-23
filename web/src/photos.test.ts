import { expect, test } from 'vitest';
import { coverDish, photoFor } from './photos';

test('dishes get the photo of their own kind', () => {
  expect(photoFor('Mutton dum biryani')).toBe('mutton-biryani');
  expect(photoFor('Kathal biryani')).toBe('veg-biryani');
  expect(photoFor('Mysore masala dosa')).toBe('masala-dosa');
  expect(photoFor('Vada pav, two')).toBe('vada-pav');
  expect(photoFor('Medu vada')).toBe('medu-vada');
  expect(photoFor('Pav bhaji')).toBe('pav-bhaji');
  expect(photoFor('Sushi platter')).toBeUndefined();
});

test('a vegetarian dish never gets a photo of meat', () => {
  const meat = ['biryani', 'mutton-biryani', 'chicken-curry', 'butter-chicken', 'kebab', 'egg-dosa'];
  for (const dish of ['Paneer butter masala', 'Dal makhani', 'Veg korma', 'Hara bhara kebab', 'Mushroom biryani', 'Onion uttapam']) {
    expect(meat).not.toContain(photoFor(dish));
  }
});

test('a kitchen without a known dish has no cover', () => {
  expect(coverDish({ menu: [] })).toBe('');
});

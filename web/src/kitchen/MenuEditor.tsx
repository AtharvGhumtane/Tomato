import { Plus } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { api, type Dish, type MenuItem, type Restaurant } from '../api';
import { rupees } from '../format';
import { useAction, usePoll } from '../hooks';
import { DishPhoto } from '../photos';
import { ReviewList } from '../Reviews';
import { Button, DietMark, Problem, Rating } from '../ui';

const NEW_DISH: Dish = { section: '', name: '', description: '', price: 0, vegetarian: true, available: true };

function DishForm({ dish = NEW_DISH, sections, onSave, onClose }: { dish?: Dish; sections: string[]; onSave: (d: Dish) => Promise<void>; onClose: () => void }) {
  const [draft, setDraft] = useState({ ...dish, price: dish.price ? String(dish.price) : '' });
  const { busy, error, run } = useAction();
  const set = (part: Partial<typeof draft>) => setDraft((d) => ({ ...d, ...part }));
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const { section, name, description, price, vegetarian, available } = draft;
    void run('save', async () => {
      await onSave({ section: section.trim(), name: name.trim(), description: description.trim(), price: Number(price), vegetarian, available });
      onClose();
    });
  };
  return (
    <form className="form dish-form" onSubmit={submit}>
      <label>
        Dish
        <input value={draft.name} onChange={(e) => set({ name: e.target.value })} maxLength={120} autoFocus required />
      </label>
      <label>
        Price in rupees
        <input type="number" value={draft.price} onChange={(e) => set({ price: e.target.value })} min={1} max={10_000_000} step={1} required />
      </label>
      <label>
        Part of the menu
        <input value={draft.section} onChange={(e) => set({ section: e.target.value })} maxLength={60} list="sections" placeholder="Starters, Thali, Drinks" required />
        <datalist id="sections">
          {sections.map((s) => (
            <option key={s} value={s} />
          ))}
        </datalist>
      </label>
      <label>
        What is in it?
        <input value={draft.description} onChange={(e) => set({ description: e.target.value })} maxLength={300} />
      </label>
      <label className="check">
        <input type="checkbox" checked={draft.vegetarian} onChange={(e) => set({ vegetarian: e.target.checked })} />
        Vegetarian
      </label>
      <div className="row">
        <Button busy={!!busy}>Save dish</Button>
        <Button type="button" look="quiet" onClick={onClose}>
          Close without saving
        </Button>
      </div>
      <Problem>{error}</Problem>
    </form>
  );
}

function DishRow({ kitchen, item, sections, onChange }: { kitchen: string; item: MenuItem; sections: string[]; onChange: () => Promise<void> }) {
  const [mode, setMode] = useState<'view' | 'edit' | 'remove'>('view');
  const { busy, error, run } = useAction();
  const { id, ...dish } = item;
  const save = async (next: Dish) => {
    await api.updateDish(kitchen, id, next);
    await onChange();
  };
  if (mode === 'edit') {
    return (
      <li>
        <DishForm dish={dish} sections={sections} onSave={save} onClose={() => setMode('view')} />
      </li>
    );
  }
  return (
    <li className={item.available ? 'dish' : 'dish dish-out'}>
      <DishPhoto dish={item.name} />
      <div>
        <h3>
          <DietMark vegetarian={item.vegetarian} /> {item.name}
        </h3>
        {item.description && <p>{item.description}</p>}
        <Problem>{error}</Problem>
      </div>
      <span className="price">{rupees(item.price)}</span>
      {mode === 'remove' ? (
        <div className="dish-tools">
          <Button busy={!!busy} onClick={() => run('remove', async () => (await api.removeDish(kitchen, id), onChange()))}>
            Remove dish
          </Button>
          <Button look="quiet" onClick={() => setMode('view')}>
            Keep it
          </Button>
        </div>
      ) : (
        <div className="dish-tools">
          <Button look="line" busy={!!busy} onClick={() => run('stock', () => save({ ...dish, available: !dish.available }))}>
            {item.available ? 'Mark sold out' : 'Back in stock'}
          </Button>
          <Button look="quiet" onClick={() => setMode('edit')} aria-label={`Edit ${item.name}`}>
            Edit
          </Button>
          <Button look="quiet" onClick={() => setMode('remove')} aria-label={`Remove ${item.name}`}>
            Remove
          </Button>
        </div>
      )}
    </li>
  );
}

function KitchenMenu({ kitchen, onChange }: { kitchen: Restaurant; onChange: () => Promise<void> }) {
  const [adding, setAdding] = useState(kitchen.menu.length === 0);
  const sections = [...new Set(kitchen.menu.map((m) => m.section))];
  return (
    <div className="editor">
      <div className="menu-list">
        {kitchen.menu.length === 0 && <p className="notice">Customers see {kitchen.name} as soon as it has a dish.</p>}
        {adding ? (
          <DishForm sections={sections} onSave={async (dish) => (await api.addDish(kitchen.id, dish), onChange())} onClose={() => setAdding(false)} />
        ) : (
          <Button onClick={() => setAdding(true)}>
            <Plus size={18} aria-hidden="true" /> Add a dish
          </Button>
        )}
        {sections.map((section) => (
          <section key={section}>
            <h2>{section}</h2>
            <ul>
              {kitchen.menu
                .filter((m) => m.section === section)
                .map((m) => (
                  <DishRow key={m.id} kitchen={kitchen.id} item={m} sections={sections} onChange={onChange} />
                ))}
            </ul>
          </section>
        ))}
      </div>
      <aside className="card">
        <h2>What customers say</h2>
        <Rating value={kitchen.rating} count={kitchen.rating_count} />
        <ReviewList restaurantId={kitchen.id} />
      </aside>
    </div>
  );
}

export function MenuEditor() {
  const { data, error, reload } = usePoll(api.myRestaurants, 60_000);
  const [chosen, setChosen] = useState('');
  const kitchen = data?.find((r) => r.id === chosen) ?? data?.[0];
  return (
    <>
      <div className="board-top">
        <h1 className="title">{kitchen?.name ?? 'Menu'}</h1>
        {data && data.length > 1 && (
          <label>
            Show
            <select value={kitchen?.id} onChange={(e) => setChosen(e.target.value)}>
              {data.map((r) => (
                <option key={r.id} value={r.id}>
                  {r.name}
                </option>
              ))}
            </select>
          </label>
        )}
      </div>
      <Problem>{error}</Problem>
      {kitchen && <KitchenMenu key={kitchen.id} kitchen={kitchen} onChange={reload} />}
    </>
  );
}

import { Bike, ChefHat, ShoppingBag, type LucideIcon } from 'lucide-react';
import type { JoinableRole, Point, Profile, RoleRequest, Vehicle } from '../api';
import { MapView } from '../Map';
import { LocateButton } from '../ui';

export const ROLE_WORDS: Record<Profile['role'], string> = {
  CUSTOMER: 'Order food',
  RESTAURANT: 'Run a restaurant',
  RIDER: 'Deliver orders',
  ADMIN: 'Admin',
};
export const VEHICLE_WORDS: Record<Vehicle, string> = { BICYCLE: 'Bicycle', SCOOTER: 'Scooter', MOTORCYCLE: 'Motorcycle' };

const NOTES: Record<JoinableRole, string> = {
  CUSTOMER: 'Start right away',
  RESTAURANT: 'After a short check',
  RIDER: 'After a short check',
};

const ICONS: Record<JoinableRole, LucideIcon> = { CUSTOMER: ShoppingBag, RESTAURANT: ChefHat, RIDER: Bike };

export type RoleDraft = { role: JoinableRole; vehicle: Vehicle; restaurant: string; at?: Point };
export const newDraft = (role: JoinableRole = 'CUSTOMER'): RoleDraft => ({ role, vehicle: 'SCOOTER', restaurant: '' });

export function toRequest({ role, vehicle, restaurant, at }: RoleDraft): RoleRequest {
  if (role === 'RIDER') return { role, vehicle };
  if (role === 'CUSTOMER') return { role };
  if (!at) throw new Error('Tap the map to show where your restaurant is.');
  return { role, restaurant: { name: restaurant.trim(), ...at } };
}

type Props = { draft: RoleDraft; onChange: (draft: RoleDraft) => void; choices?: JoinableRole[] };

/** Asks for a role and the details that role needs. */
export function RoleFields({ draft, onChange, choices = ['CUSTOMER', 'RESTAURANT', 'RIDER'] }: Props) {
  const place = (at: Point) => onChange({ ...draft, at });
  return (
    <>
      {choices.length > 1 && (
        <fieldset className="choices">
          <legend>I want to</legend>
          {choices.map((role) => {
            const Icon = ICONS[role];
            return (
              <label key={role}>
                <input type="radio" name="role" checked={draft.role === role} onChange={() => onChange({ ...draft, role })} />
                <Icon size={24} aria-hidden="true" />
                <strong>{ROLE_WORDS[role]}</strong>
                <span>{NOTES[role]}</span>
              </label>
            );
          })}
        </fieldset>
      )}
      {draft.role === 'RIDER' && (
        <label>
          What do you ride?
          <select value={draft.vehicle} onChange={(e) => onChange({ ...draft, vehicle: e.target.value as Vehicle })}>
            {Object.entries(VEHICLE_WORDS).map(([value, words]) => (
              <option key={value} value={value}>
                {words}
              </option>
            ))}
          </select>
        </label>
      )}
      {draft.role === 'RESTAURANT' && (
        <>
          <label>
            Restaurant name
            <input value={draft.restaurant} onChange={(e) => onChange({ ...draft, restaurant: e.target.value })} maxLength={80} required />
          </label>
          <div>
            <p className="label">Where is it?</p>
            <p className="hint">Tap the map at your door. Riders collect food there.</p>
            <div className="place-map">
              <MapView
                label="Restaurant location"
                markers={draft.at ? [{ id: 'here', kind: 'home', at: draft.at, label: 'Your restaurant' }] : []}
                center={draft.at}
                onPick={place}
              />
            </div>
            <LocateButton onFound={place} />
          </div>
        </>
      )}
    </>
  );
}

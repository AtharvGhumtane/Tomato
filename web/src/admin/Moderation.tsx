import { useState } from 'react';
import { api } from '../api';
import { usePoll } from '../hooks';
import { ReviewList } from '../Reviews';
import { Problem, Rating } from '../ui';

/** Lets admins hide abusive reviews. Hidden reviews do not count towards the rating. */
export function Moderation() {
  const { data, error, reload } = usePoll(api.restaurants, 30_000);
  const [chosen, setChosen] = useState('');
  const kitchen = data?.find((r) => r.id === chosen) ?? data?.[0];
  return (
    <>
      <div className="board-top">
        <h1 className="title">Reviews</h1>
        <label>
          Kitchen
          <select value={kitchen?.id ?? ''} onChange={(e) => setChosen(e.target.value)}>
            {data?.map((r) => (
              <option key={r.id} value={r.id}>
                {r.name} ({r.rating_count})
              </option>
            ))}
          </select>
        </label>
        {kitchen && <Rating value={kitchen.rating} count={kitchen.rating_count} />}
      </div>
      <Problem>{error}</Problem>
      {kitchen && <ReviewList restaurantId={kitchen.id} onModerate={reload} />}
    </>
  );
}

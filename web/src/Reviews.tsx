import { useState, type FormEvent } from 'react';
import { api, type Order, type Review } from './api';
import { day } from './format';
import { useAction, usePoll } from './hooks';
import { Button, Problem } from './ui';

const SCALE = [1, 2, 3, 4, 5];

const Stars = ({ count }: { count: number }) => (
  <span className="stars" role="img" aria-label={`${count} of 5 stars`}>
    {SCALE.map((n) => (
      <span key={n} className={n <= count ? 'on' : ''}>
        ★
      </span>
    ))}
  </span>
);

/** Reviews of one restaurant, newest first. With `onModerate` each one gets a button to hide or show it. */
export function ReviewList({ restaurantId, onModerate }: { restaurantId: string; onModerate?: () => Promise<void> }) {
  const { data, error, reload } = usePoll(() => api.reviews(restaurantId), 60_000, restaurantId);
  if (error && !data) return <Problem>{error}</Problem>;
  if (data?.length === 0) return <p className="hint">No reviews yet.</p>;
  return (
    <ul className="reviews">
      {data?.map((r) => (
        <ReviewRow key={r.id} review={r} onChange={onModerate && (async () => void (await Promise.all([reload(), onModerate()])))} />
      ))}
    </ul>
  );
}

function ReviewRow({ review, onChange }: { review: Review; onChange?: () => Promise<void> }) {
  const { busy, error, run } = useAction();
  return (
    <li className={review.hidden ? 'review-hidden' : ''}>
      <p>
        <Stars count={review.stars} /> <span className="hint">{day(review.created_at)}</span>
        {review.hidden && <strong> Hidden from customers</strong>}
      </p>
      {review.comment && <p>{review.comment}</p>}
      {onChange && (
        <Button look="quiet" busy={!!busy} onClick={() => run('hide', async () => (await api.hideReview(review.id, !review.hidden), onChange()))}>
          {review.hidden ? 'Show again' : 'Hide'}
        </Button>
      )}
      <Problem>{error}</Problem>
    </li>
  );
}

/** Asks for a review of a delivered order, or shows the one already given. */
export function RateOrder({ order, onDone }: { order: Order; onDone: () => Promise<void> }) {
  const [stars, setStars] = useState(0);
  const [comment, setComment] = useState('');
  const { busy, error, run } = useAction();
  if (order.review_stars) {
    return (
      <p className="rated">
        You gave {order.restaurant.name} <Stars count={order.review_stars} />
      </p>
    );
  }
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run('review', async () => (await api.review(order.id, stars, comment.trim()), onDone()));
  };
  return (
    <form className="form rate" onSubmit={submit}>
      <fieldset>
        <legend>How was the food?</legend>
        {SCALE.map((n) => (
          <label key={n} className={n <= stars ? 'on' : ''}>
            <input type="radio" name="stars" checked={stars === n} onChange={() => setStars(n)} aria-label={n === 1 ? '1 star' : `${n} stars`} />
            <span aria-hidden="true">★</span>
          </label>
        ))}
      </fieldset>
      {stars > 0 && (
        <>
          <label>
            Anything others should know? (optional)
            <textarea value={comment} onChange={(e) => setComment(e.target.value)} maxLength={500} rows={3} />
          </label>
          <Button busy={!!busy}>Send review</Button>
        </>
      )}
      <Problem>{error}</Problem>
    </form>
  );
}

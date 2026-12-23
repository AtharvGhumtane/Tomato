import { useState, type FormEvent } from 'react';
import { api, type Order, type Review } from './api';
import { clock, day } from './format';
import { useAction, usePoll } from './hooks';
import { Avatar, Button, Problem } from './ui';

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
      <Avatar name={review.author ?? 'A customer'} />
      <p>
        <strong>{review.author ?? 'A customer'}</strong>{' '}
        <span className="hint">
          {day(review.created_at)}, {clock(review.created_at)}
        </span>
        {review.hidden && <strong> Hidden from customers</strong>}
      </p>
      <Stars count={review.stars} />
      {review.comment && <p className="review-words">{review.comment}</p>}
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
export function RateOrder({ order, onDone, title = 'How was the food?' }: { order: Order; onDone: () => Promise<unknown>; title?: string }) {
  const [stars, setStars] = useState(0);
  const [comment, setComment] = useState('');
  const { busy, error, run } = useAction(stars);
  if (order.review_stars) {
    return (
      <p className="rated">
        You gave {order.restaurant.name} <Stars count={order.review_stars} />
      </p>
    );
  }
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run('review', async () => {
      if (!stars) throw new Error('Choose how many stars first.');
      await api.review(order.id, stars, comment.trim());
      await onDone();
    });
  };
  return (
    <form className="form rate" onSubmit={submit}>
      <fieldset>
        <legend>{title}</legend>
        {SCALE.map((n) => (
          <label key={n} className={n <= stars ? 'on' : ''}>
            <input type="radio" name="stars" checked={stars === n} onChange={() => setStars(n)} aria-label={n === 1 ? '1 star' : `${n} stars`} />
            <span aria-hidden="true">★</span>
          </label>
        ))}
      </fieldset>
      <label>
        Anything others should know? (optional)
        <textarea value={comment} onChange={(e) => setComment(e.target.value)} maxLength={500} rows={3} />
      </label>
      <p className="hint">Everyone can see your name with your review.</p>
      <Button busy={!!busy}>Send review</Button>
      <Problem>{error}</Problem>
    </form>
  );
}

/** On a restaurant's page: reviews the customer's latest delivered order from there, or says when they can. */
export function DropReview({ restaurant, onDone }: { restaurant: { id: string; name: string }; onDone: () => Promise<unknown> }) {
  const { data, error, reload } = usePoll(api.orders, 30_000);
  if (!data) return <Problem>{error}</Problem>;
  const eaten = data.filter((o) => o.restaurant.id === restaurant.id && o.status === 'DELIVERED');
  const order = eaten.find((o) => !o.review_stars);
  if (order) return <RateOrder key={order.id} title="Drop a review" order={order} onDone={() => Promise.all([reload(), onDone()])} />;
  return (
    <p className="notice">
      {eaten.length
        ? 'Thank you for your review. You can drop another one after your next order from here.'
        : `You can drop a review here once ${restaurant.name} has delivered an order to you.`}
    </p>
  );
}

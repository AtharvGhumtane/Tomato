import type { ReactNode } from 'react';

/** The page people see before they are signed in. */
export const Door = ({ children }: { children: ReactNode }) => (
  <main className="door">
    <div className="door-board">
      <h1>
        Tomato
        <br />
        Live
      </h1>
      <p>Hot food from Mumbai kitchens, followed to your door.</p>
    </div>
    <div className="door-form">{children}</div>
  </main>
);

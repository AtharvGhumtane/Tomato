import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';
import { SIGNED_OUT, tokenStore, type Role } from './api';

type User = { id: string; role: Role; readOnly: boolean };
type Session = { user: User | null; signIn: (token: string) => void; signOut: () => void };

const SessionContext = createContext<Session | null>(null);

function readUser(): User | null {
  try {
    const payload = tokenStore.get()!.split('.')[1]!.replaceAll('-', '+').replaceAll('_', '/');
    const claims = JSON.parse(atob(payload));
    return claims.exp * 1000 > Date.now() ? { id: claims.sub, role: claims.role, readOnly: claims.read_only === true } : null;
  } catch {
    return null;
  }
}

export function SessionProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState(readUser);
  useEffect(() => {
    const clear = () => setUser(null);
    window.addEventListener(SIGNED_OUT, clear);
    return () => window.removeEventListener(SIGNED_OUT, clear);
  }, []);
  const session: Session = {
    user,
    signIn: (token) => {
      tokenStore.set(token);
      setUser(readUser());
    },
    signOut: () => {
      tokenStore.clear();
      setUser(null);
    },
  };
  return <SessionContext value={session}>{children}</SessionContext>;
}

export const useSession = () => useContext(SessionContext)!;

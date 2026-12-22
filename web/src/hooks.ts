import { useCallback, useEffect, useRef, useState } from 'react';

/**
 * Loads now and then every `ms`, but not while the tab is hidden. Keeps the last good data when a load fails.
 * A new `key` loads again at once, and answers to older requests are ignored.
 */
export function usePoll<T>(load: () => Promise<T>, ms: number, key = '') {
  const [data, setData] = useState<T>();
  const [error, setError] = useState<string>();
  const latest = useRef(load);
  latest.current = load;
  const request = useRef(0);

  const reload = useCallback(async () => {
    const id = ++request.current;
    try {
      const result = await latest.current();
      if (id !== request.current) return;
      setData(result);
      setError(undefined);
    } catch (e) {
      if (id === request.current) setError((e as Error).message);
    }
  }, []);

  useEffect(() => {
    void reload();
    const tick = () => document.hidden || void reload();
    const timer = setInterval(tick, ms);
    document.addEventListener('visibilitychange', tick);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', tick);
      request.current++;
    };
  }, [reload, ms, key]);

  return { data, error, reload };
}

export function useDelayed<T>(value: T, ms: number) {
  const [delayed, setDelayed] = useState(value);
  useEffect(() => {
    const timer = setTimeout(() => setDelayed(value), ms);
    return () => clearTimeout(timer);
  }, [value, ms]);
  return delayed;
}

export function useNow(ms: number) {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), ms);
    return () => clearInterval(timer);
  }, [ms]);
  return now;
}

/** Runs one action at a time and exposes its progress and error. The error goes away when `input` changes. */
export function useAction(input?: unknown) {
  const [busy, setBusy] = useState<string>();
  const [error, setError] = useState<string>();
  useEffect(() => setError(undefined), [input]);
  const run = async (name: string, action: () => Promise<unknown>) => {
    if (busy) return;
    setBusy(name);
    setError(undefined);
    try {
      await action();
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(undefined);
    }
  };
  return { busy, error, run };
}

export function useStored<T>(key: string, initial: T, storage: Storage = localStorage) {
  const [value, setValue] = useState<T>(() => {
    try {
      const saved = storage.getItem(key);
      return saved === null ? initial : JSON.parse(saved);
    } catch {
      return initial;
    }
  });
  useEffect(() => {
    storage.setItem(key, JSON.stringify(value));
  }, [key, value, storage]);
  return [value, setValue] as const;
}

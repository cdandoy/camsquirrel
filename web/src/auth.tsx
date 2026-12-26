import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { getAuthState, SIGNED_OUT, type Me } from './api';
import { message } from './format';
import { LoginPage } from './pages/LoginPage';
import { SetupPage } from './pages/SetupPage';

interface Auth {
  user: Me;
  /** Until then, an administrator can change something without the password. By the clock of this browser. */
  unlockedUntil: number;
  /** After a login or a logout. */
  reload: () => Promise<void>;
}

const AuthContext = createContext<Auth | undefined>(undefined);

export const useAuth = () => useContext(AuthContext)!;

/** Shows its children only to a user. The others see the login, or the form for the first account. */
export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<Awaited<ReturnType<typeof getAuthState>>>();
  const [unlockedUntil, setUnlockedUntil] = useState(0);
  const [error, setError] = useState<string>();

  const reload = useCallback(async () => {
    try {
      const next = await getAuthState();
      setState(next);
      setUnlockedUntil(next.unlockedSeconds ? Date.now() + next.unlockedSeconds * 1000 : 0);
      setError(undefined);
    } catch (e) {
      setError(message(e));
    }
  }, []);

  useEffect(() => {
    reload();
    window.addEventListener(SIGNED_OUT, reload);
    return () => window.removeEventListener(SIGNED_OUT, reload);
  }, [reload]);

  // The server is not there yet.
  useEffect(() => {
    if (!error) return;
    const timer = setInterval(reload, 3000);
    return () => clearInterval(timer);
  }, [error, reload]);

  // The server sends a new object each time, the pages need a new one only after a change.
  const user = state?.user;
  const auth = useMemo(() => (user ? { user, unlockedUntil, reload } : undefined), [user?.id, user?.name, user?.admin, unlockedUntil, reload]);
  if (!state) return error ? <p role="alert" className="grid h-dvh place-items-center p-4 text-center text-sm text-muted">{error}</p> : null;
  if (state.setup) return <SetupPage needsCode={state.setupCode} onDone={async () => location.replace('/welcome')} />;
  if (!auth) return <LoginPage onDone={reload} />;
  return <AuthContext value={auth}>{children}</AuthContext>;
}

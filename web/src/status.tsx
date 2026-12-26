import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { getCameras, getSystem, type Camera, type SystemInfo } from './api';
import { useAuth } from './auth';
import { message } from './format';

interface Status {
  /** undefined until the first answer of the server. */
  cameras?: Camera[];
  /** Only for an administrator. */
  system?: SystemInfo;
  error?: string;
  refresh: () => Promise<void>;
}

const StatusContext = createContext<Status>({ refresh: async () => {} });

export const useStatus = () => useContext(StatusContext);

/** The state of the cameras and of the server, read again every 3 s. */
export function StatusProvider({ children }: { children: ReactNode }) {
  const [cameras, setCameras] = useState<Camera[]>();
  const [system, setSystem] = useState<SystemInfo>();
  const [error, setError] = useState<string>();

  const { admin } = useAuth().user;

  const refresh = useCallback(async () => {
    try {
      const [c, s] = await Promise.all([getCameras(), admin ? getSystem() : undefined]);
      setCameras(c);
      setSystem(s);
      setError(undefined);
    } catch (e) {
      setError(message(e));
    }
  }, [admin]);

  useEffect(() => {
    refresh();
    const timer = setInterval(refresh, 3000);
    return () => clearInterval(timer);
  }, [refresh]);

  const status = useMemo(() => ({ cameras, system, error, refresh }), [cameras, system, error, refresh]);
  return <StatusContext value={status}>{children}</StatusContext>;
}

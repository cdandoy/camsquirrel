import { LockOpen } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { lock, setAskPassword, unlock } from '../api';
import { useAuth } from '../auth';
import { Dialog } from './Dialog';
import { EntryForm, text } from './EntryPage';
import { PasswordInput } from './PasswordInput';

/** Asks an administrator for the password when the server refuses a change without it. */
export function UnlockDialog() {
  const { reload } = useAuth();
  const answer = useRef<(unlocked: boolean) => void>(undefined);
  const [open, setOpen] = useState(false);
  useEffect(() => {
    setAskPassword(() => new Promise((resolve) => { answer.current = resolve; setOpen(true); }));
    return () => { setAskPassword(undefined); answer.current?.(false); };
  }, []);
  function close(unlocked: boolean) {
    setOpen(false);
    answer.current?.(unlocked);
  }
  if (!open) return null;
  return (
    <Dialog title="Enter your password" onClose={() => close(false)}>
      <p className="mb-4 text-sm text-muted">This needs your password. This browser then does not ask again for 60 minutes.</p>
      <EntryForm button="Continue" onSubmit={async (data) => { await unlock(text(data, 'password')); reload(); close(true); }}>
        <label className="block text-sm">Your password
          <PasswordInput name="password" required autoComplete="current-password" />
        </label>
      </EntryForm>
    </Dialog>
  );
}

/** Shows how long changes are possible without the password. A click ends it. */
export function UnlockedBadge() {
  const { user, unlockedUntil, reload } = useAuth();
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    setNow(Date.now());
    if (unlockedUntil <= Date.now()) return;
    const timer = setInterval(() => setNow(Date.now()), 5000);
    return () => clearInterval(timer);
  }, [unlockedUntil]);
  if (!user.admin || unlockedUntil <= now) return null;
  return (
    <button type="button" onClick={() => lock().finally(reload)} title="Changes are possible without your password. Click to lock them now."
      className="inline-flex items-center gap-2 rounded-full bg-amber-500/15 px-3 py-1 font-medium text-amber-300 hover:bg-amber-500/25">
      <LockOpen className="size-4" aria-hidden />Unlocked, {Math.ceil((unlockedUntil - now) / 60_000)} min
    </button>
  );
}

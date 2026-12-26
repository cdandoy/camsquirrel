import { useEffect, useState, type FormEvent, type ReactNode } from 'react';
import { ApiError } from '../api';
import { message } from '../format';
import { PasswordInput } from './PasswordInput';

/** The frame of the pages before the login. */
export function EntryPage({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="grid min-h-dvh place-items-center p-4">
      <main className="panel w-full max-w-sm p-6 text-sm">
        <img src="/icon-192.png" alt="" className="mx-auto size-14" />
        <h1 className="mt-3 mb-5 text-center text-xl font-semibold">{title}</h1>
        {children}
      </main>
    </div>
  );
}

/** A form that shows the error of the server under its fields. With `onCancel`, for a dialog: the buttons Cancel and `button`. */
export function EntryForm({ button, onSubmit, onCancel, children }: { button: string; onSubmit: (data: FormData) => Promise<unknown>; onCancel?: () => void; children: ReactNode }) {
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  /** After a wrong password: when the next attempt is possible, and the seconds until then. */
  const [nextAt, setNextAt] = useState(0);
  const [wait, setWait] = useState(0);
  useEffect(() => {
    // From the clock: a browser slows down the timers of a page in the background.
    const update = () => setWait(Math.max(0, Math.ceil((nextAt - Date.now()) / 1000)));
    update();
    if (nextAt <= Date.now()) return;
    const timer = setInterval(() => { update(); if (nextAt <= Date.now()) clearInterval(timer); }, 100);
    return () => clearInterval(timer);
  }, [nextAt]);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError(undefined);
    try {
      await onSubmit(new FormData(event.currentTarget));
    } catch (e) {
      setError(message(e));
      const seconds = e instanceof ApiError ? e.waitSeconds ?? 0 : 0;
      setWait(seconds);
      setNextAt(Date.now() + seconds * 1000);
    }
    setBusy(false);
  }
  return (
    <form onSubmit={submit} className="space-y-4">
      {children}
      {error && (
        <div className="rounded-lg border border-red-400/30 bg-red-500/10 p-3">
          <p role="alert" className="text-red-300">{error}</p>
          {wait > 0 && <p className="mt-1 font-medium tabular-nums">You can try again in {wait} {wait === 1 ? 'second' : 'seconds'}.</p>}
        </div>
      )}
      <div className="flex justify-end gap-2">
        {onCancel && <button type="button" className="btn" onClick={onCancel}>Cancel</button>}
        <button type="submit" className={`btn btn-primary ${onCancel ? '' : 'w-full'}`} disabled={busy || wait > 0}>{busy ? 'One moment…' : button}</button>
      </div>
    </form>
  );
}

export const text = (data: FormData, name: string) => String(data.get(name) ?? '');

/** The password of a NewPasswordField with `confirm`. */
export function confirmedPassword(data: FormData) {
  if (text(data, 'password') !== text(data, 'confirm')) throw new Error('The two passwords are not the same.');
  return text(data, 'password');
}

export function NameField({ autoFocus = true }: { autoFocus?: boolean }) {
  return (
    <label className="block">Name
      <input name="name" required maxLength={40} autoFocus={autoFocus} autoComplete="username" autoCapitalize="words" className="input mt-1" />
    </label>
  );
}

/** For a password that the person chooses. `confirm`: the label of a second field, for the same password again. */
export function NewPasswordField({ label = 'Password', confirm, autoFocus }: { label?: string; confirm?: string; autoFocus?: boolean }) {
  return (
    <div>
      <label className="block">{label}
        <PasswordInput name="password" required minLength={8} maxLength={200} autoFocus={autoFocus} autoComplete="new-password" />
      </label>
      <p className="hint">At least 8 characters.</p>
      {confirm && (
        <label className="mt-4 block">{confirm}
          <PasswordInput name="confirm" required maxLength={200} autoComplete="new-password" />
        </label>
      )}
    </div>
  );
}

export function CodeField() {
  return (
    <div>
      <label className="block">Code
        <input name="code" required autoComplete="off" autoCapitalize="characters" spellCheck={false} placeholder="ABCD-EFGH-JKLM" className="input mt-1 font-mono" />
      </label>
      <p className="hint">It is in the file access-code.txt, in the data folder of the server, for 15 minutes.</p>
    </div>
  );
}

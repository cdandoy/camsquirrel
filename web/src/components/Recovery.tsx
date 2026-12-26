import { useEffect, useState, type FormEvent } from 'react';
import { confirmRecoveryCode, getRecovery, getRecoveryCodes, restoreRecordings, type Recovery } from '../api';
import { message } from '../format';
import { Dialog } from './Dialog';

/** The state of the recovery, read again while a restore runs. */
export function useRecovery() {
  const [recovery, setRecovery] = useState<Recovery>();
  const [error, setError] = useState<string>();
  const running = recovery?.restore.running;
  useEffect(() => {
    const load = () => getRecovery().then(setRecovery, (e) => setError(message(e)));
    if (!running) { if (running === undefined) load(); return; }
    const timer = setInterval(load, 1000);
    return () => clearInterval(timer);
  }, [running]);
  return { recovery, setRecovery, error, setError };
}

/** The key of the remote recordings as text: to keep it elsewhere, or to enter the one of a lost computer. */
export function RecoveryPanel() {
  const { recovery, setRecovery, error, setError } = useRecovery();
  const [codes, setCodes] = useState<string[]>();
  const [restoring, setRestoring] = useState(false);
  const failed = (e: unknown) => setError(message(e));
  const state = recovery?.restore;

  function backup() {
    setError(undefined);
    getRecoveryCodes().then((r) => setCodes(r.codes), failed);
  }

  return (
    <>
      <div className="flex flex-wrap items-center gap-3 text-sm">
        <button type="button" className="btn" onClick={backup}>Backup</button>
        <button type="button" className="btn" disabled={state?.running} onClick={() => { setError(undefined); setRestoring(true); }}>Restore</button>
        {recovery?.saved && <span className="text-emerald-300">You have copied the code.</span>}
      </div>
      {recovery?.saved === false && <p className="mt-3 text-sm text-amber-300">You have not copied the recovery code yet. If this computer is lost now, so are the recordings in the remote storage.</p>}
      {state?.running && <p role="status" className="mt-3 text-sm text-muted">Restoring: {(state.recordings + state.photos).toLocaleString()} of {state.found.toLocaleString()}</p>}
      {state?.done && (
        <p role="status" className="mt-3 text-sm text-emerald-300">
          Restored: {state.recordings.toLocaleString()} new recordings, {state.photos.toLocaleString()} new photos, {state.cameras} new cameras. The cameras are off until you enter their passwords.
        </p>
      )}
      {(error ?? state?.error) && <p role="alert" className="mt-3 text-sm text-red-300">{error ?? state?.error}</p>}
      {codes && <BackupDialog codes={codes} onSaved={setRecovery} onClose={() => setCodes(undefined)} />}
      {restoring && <RestoreDialog onStarted={setRecovery} onClose={() => setRestoring(false)} />}
    </>
  );
}

/** A copy of the code counts as saved, with the button or of the selected text. */
function BackupDialog({ codes, onSaved, onClose }: { codes: string[]; onSaved: (r: Recovery) => void; onClose: () => void }) {
  const [copied, setCopied] = useState(false);
  const [error, setError] = useState<string>();
  const failed = (e: unknown) => setError(message(e));
  const saved = () => { setCopied(true); confirmRecoveryCode().then(onSaved, failed); };
  return (
    <Dialog title="Recovery code" onClose={onClose}>
      <p className="mb-4 text-sm text-muted">Copy it to a password manager, away from this computer.</p>
      <p onCopy={saved} className="rounded-lg border border-line bg-page p-4 font-mono text-sm break-words select-all">{codes[0]}</p>
      {codes.length > 1 && (
        <div className="mt-3 text-sm text-muted">
          Older codes, for the recordings from before the restore:
          {codes.slice(1).map((c) => <p key={c} className="mt-1 font-mono break-words select-all">{c}</p>)}
        </div>
      )}
      {error && <p role="alert" className="mt-3 text-sm text-red-300">{error}</p>}
      <footer className="mt-5 flex items-center justify-end gap-3 text-sm">
        {copied && <span role="status" className="text-emerald-300">Copied.</span>}
        <button type="button" className="btn" onClick={onClose}>Close</button>
        {/* Only with HTTPS or on this computer. */}
        {navigator.clipboard && <button type="button" className="btn btn-primary" onClick={() => navigator.clipboard.writeText(codes[0]).then(saved, failed)}>Copy</button>}
      </footer>
    </Dialog>
  );
}

function RestoreDialog({ onStarted, onClose }: { onStarted: (r: Recovery) => void; onClose: () => void }) {
  return (
    <Dialog title="Restore" onClose={onClose}>
      <p className="mb-4 text-sm text-muted">
        First configure the S3 bucket of the lost computer. CamSquirrel then finds its recordings, motions and cameras again. Cameras that you have already added here can appear twice.
      </p>
      <RestoreForm onStarted={(r) => { onStarted(r); onClose(); }} onClose={onClose} />
    </Dialog>
  );
}

/** For a new installation: finds the recordings of the old one in the store. */
export function RestoreForm({ onStarted, onClose, disabled }: { onStarted: (r: Recovery) => void; onClose?: () => void; disabled?: boolean }) {
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  function start(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const code = String(new FormData(event.currentTarget).get('code'));
    setBusy(true);
    setError(undefined);
    restoreRecordings(code).then(onStarted, (e) => setError(message(e))).finally(() => setBusy(false));
  }
  return (
    <form onSubmit={start}>
      <label className="block text-sm">Recovery code of the lost computer
        <input name="code" required disabled={disabled} className="input mt-1 font-mono disabled:opacity-50" placeholder="CSQ1-…" autoComplete="off" spellCheck={false} />
      </label>
      {error && <p role="alert" className="mt-3 text-sm text-red-300">{error}</p>}
      <footer className={`mt-5 flex gap-3 ${onClose ? 'justify-end' : ''}`}>
        {onClose && <button type="button" className="btn" onClick={onClose}>Close</button>}
        <button type="submit" className="btn btn-primary" disabled={busy || disabled}>{busy ? 'Reading the store…' : 'Restore'}</button>
      </footer>
    </form>
  );
}

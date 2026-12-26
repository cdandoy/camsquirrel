import { QRCodeSVG } from 'qrcode.react';
import { useEffect, useRef, useState } from 'react';
import { cancelInvite, createInvite, getInvite, permitInvite, type Invite, type InviteProgress, type User } from '../api';
import { message } from '../format';
import { codeUrl } from '../qr';
import { Dialog } from './Dialog';
import { isComplete, NO_PERMISSIONS, PermissionFields } from './PermissionFields';

/** Shows a QR code. For a new user, it asks for the permissions as soon as a device has scanned the code. */
export function InviteDialog({ user, onClose, onChanged }: { user?: User; onClose: () => void; onChanged: () => void }) {
  const [invite, setInvite] = useState<Invite>();
  const [progress, setProgress] = useState<InviteProgress>();
  const [permissions, setPermissions] = useState(NO_PERMISSIONS);
  const [error, setError] = useState<string>();
  const [attempt, setAttempt] = useState(0);
  /** Closing the dialog then does not cancel the invitation. */
  const keep = useRef(false);

  useEffect(() => {
    let current = true;
    let id: string | undefined;
    const cancel = () => { if (id && !keep.current) cancelInvite(id).catch(() => {}); };
    setInvite(undefined);
    setProgress(undefined);
    setError(undefined);
    createInvite(user?.id ?? null).then((i) => {
      id = i.id;
      if (current) setInvite(i);
      else cancel();
    }, (e) => current && setError(message(e)));
    return () => { current = false; cancel(); };
  }, [user?.id, attempt]);

  const state = progress?.state ?? 'OPEN';
  useEffect(() => {
    if (!invite || state === 'DONE' || error) return;
    const timer = setInterval(() => getInvite(invite.id).then(setProgress, (e) => setError(message(e))), 1000);
    return () => clearInterval(timer);
  }, [invite, state, error]);
  useEffect(() => { if (state === 'DONE') { keep.current = true; onChanged(); } }, [state]);

  const save = () => {
    keep.current = true;
    permitInvite(invite!.id, permissions).then(setProgress, (e) => { keep.current = false; setError(message(e)); });
  };

  const title = user ? `New password for ${user.name}` : 'Add a user';
  let content;
  if (error) {
    content = (
      <>
        <p role="alert" className="text-red-300">{error}</p>
        <footer className="mt-5 flex justify-end gap-2"><button type="button" className="btn btn-primary" onClick={() => { keep.current = false; setAttempt((n) => n + 1); }}>New QR code</button></footer>
      </>
    );
  } else if (!invite) {
    content = null;
  } else if (state === 'OPEN') {
    const url = codeUrl('join', invite);
    content = (
      <div className="text-center">
        <p>{user ? `${user.name} scans this code with their phone and chooses a new password.` : 'The new user scans this code with the CamSquirrel app or the camera of their phone.'}</p>
        <div className="mx-auto my-4 w-fit rounded-xl bg-white p-4"><QRCodeSVG value={url} size={224} title="QR code" /></div>
        <p className="hint">The phone must be in the same network, at {new URL(url).host}. The code works one time, for 10 minutes.</p>
      </div>
    );
  } else if (state === 'DONE' || user || progress?.permitted) {
    content = (
      <>
        <p role="status">
          {state === 'DONE' ? (user ? `${progress!.name} has a new password.` : `${progress!.name} can now use CamSquirrel.`)
            : user ? 'The code is scanned. The new password is not there yet.' : 'Saved. The new user can continue after they choose a name and a password.'}
        </p>
        <footer className="mt-5 flex justify-end gap-2"><button type="button" className="btn btn-primary" onClick={onClose}>{state === 'DONE' ? 'Done' : 'Close'}</button></footer>
      </>
    );
  } else {
    content = (
      <>
        <p role="status" className="mb-4">{progress!.name ? <>The new user is <strong>{progress!.name}</strong>.</> : 'The code is scanned. The new user now chooses a name.'}</p>
        <PermissionFields value={permissions} onChange={setPermissions} />
        <footer className="mt-5 flex justify-end gap-2">
          <button type="button" className="btn" onClick={onClose}>Refuse</button>
          <button type="button" className="btn btn-primary" disabled={!isComplete(permissions)} onClick={save}>Save</button>
        </footer>
      </>
    );
  }
  return <Dialog title={title} onClose={onClose}><div className="text-sm">{content}</div></Dialog>;
}

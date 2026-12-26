import { KeyRound, LockOpen, Pencil, QrCode, Trash2, UserPlus } from 'lucide-react';
import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { addUser, getUsers, removeUser, setUserPermissions, unlockUser, type User } from '../api';
import { useAuth } from '../auth';
import { Dialog } from './Dialog';
import { NameField, NewPasswordField, text } from './EntryPage';
import { InviteDialog } from './InviteDialog';
import { isComplete, NO_PERMISSIONS, PermissionFields } from './PermissionFields';
import { message } from '../format';
import { useStatus } from '../status';

/** Adds a user by hand, or changes the permissions of the given one. */
function UserForm({ user, onClose, onSaved }: { user?: User; onClose: () => void; onSaved: () => void }) {
  const [permissions, setPermissions] = useState(user ?? NO_PERMISSIONS);
  const [error, setError] = useState<string>();
  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    const { admin, allCameras, cameras } = permissions;
    const input = { admin, allCameras, cameras };
    (user ? setUserPermissions(user.id, input) : addUser(text(data, 'name'), text(data, 'password'), input)).then(onSaved, (e) => setError(message(e)));
  }
  return (
    <Dialog title={user ? `Permissions of ${user.name}` : 'Add a user by hand'} onClose={onClose}>
      <form onSubmit={save} className="space-y-4 text-sm" autoComplete="off">
        {!user && <><NameField /><NewPasswordField /></>}
        <PermissionFields value={permissions} onChange={setPermissions} />
        {error && <p role="alert" className="text-red-300">{error}</p>}
        <div className="flex justify-end gap-2">
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          <button type="submit" className="btn btn-primary" disabled={!isComplete(permissions)}>{user ? 'Save' : 'Add'}</button>
        </div>
      </form>
    </Dialog>
  );
}

function RemoveDialog({ user, onClose, onRemoved }: { user: User; onClose: () => void; onRemoved: () => void }) {
  const [error, setError] = useState<string>();
  return (
    <Dialog title={`Remove ${user.name}?`} onClose={onClose}>
      <p className="text-sm">{user.name} is signed out on all devices, and can no longer sign in.</p>
      {error && <p role="alert" className="mt-3 text-sm text-red-300">{error}</p>}
      <footer className="mt-5 flex justify-end gap-2">
        <button type="button" className="btn" onClick={onClose}>Cancel</button>
        <button type="button" className="btn btn-danger" onClick={() => removeUser(user.id).then(onRemoved, (e) => setError(message(e)))}>Remove</button>
      </footer>
    </Dialog>
  );
}

type Open = { kind: 'invite' | 'edit' | 'remove'; user?: User };

export function UserList() {
  const { user: me, reload } = useAuth();
  const { cameras } = useStatus();
  const [users, setUsers] = useState<User[]>();
  const [error, setError] = useState<string>();
  const [open, setOpen] = useState<Open>();
  const load = useCallback(() => getUsers().then((u) => { setUsers(u); setError(undefined); }, (e) => setError(message(e))), []);
  useEffect(() => { load(); }, [load]);
  const close = () => setOpen(undefined);
  /** The own permissions can change too. */
  const done = () => { close(); load(); reload(); };

  const describe = (u: User) => {
    if (u.admin) return 'Administrator';
    if (u.allCameras) return 'Watches all cameras';
    const names = (cameras ?? []).filter((c) => u.cameras.includes(c.id)).map((c) => c.name);
    return names.length ? `Watches ${names.join(', ')}` : 'Watches no camera';
  };
  const action = 'rounded p-2 text-muted';

  return (
    <>
      <div className="mb-4 flex flex-wrap items-center justify-end gap-2">
        <button type="button" className="btn" onClick={() => setOpen({ kind: 'edit' })}><UserPlus className="size-4" />Add by hand</button>
        <button type="button" className="btn btn-primary" onClick={() => setOpen({ kind: 'invite' })}><QrCode className="size-4" />Add with a QR code</button>
      </div>
      {error && <p role="alert" className="mb-3 text-sm text-red-300">{error}</p>}
      <ul className="panel divide-y divide-line text-sm">
        {users?.map((u) => (
          <li key={u.id} className="flex items-center gap-3 px-4 py-3">
            <div className="min-w-0 grow">
              <p className="truncate font-medium">{u.name}{u.id === me.id && <span className="ml-2 text-xs font-normal text-muted">You</span>}{u.locked && <span className="ml-2 rounded-md bg-red-500/20 px-2 py-0.5 text-xs text-red-300">Locked</span>}</p>
              <p className="text-muted">{describe(u)}</p>
            </div>
            <div className="flex items-center whitespace-nowrap">
              {u.locked && (
                <button type="button" className="btn mr-1" aria-label={`Unlock ${u.name}`} title="Allow new attempts to sign in"
                  onClick={() => unlockUser(u.id).then(load, (e) => setError(message(e)))}><LockOpen className="size-4" />Unlock</button>
              )}
              <button type="button" aria-label={`Permissions of ${u.name}`} title="Permissions" onClick={() => setOpen({ kind: 'edit', user: u })} className={`${action} hover:text-accent`}><Pencil className="size-4" /></button>
              {u.id !== me.id && (
                <>
                  <button type="button" aria-label={`New password for ${u.name}`} title="New password, with a QR code" onClick={() => setOpen({ kind: 'invite', user: u })} className={`${action} hover:text-accent`}><KeyRound className="size-4" /></button>
                  <button type="button" aria-label={`Remove ${u.name}`} title="Remove" onClick={() => setOpen({ kind: 'remove', user: u })} className={`${action} hover:text-red-300`}><Trash2 className="size-4" /></button>
                </>
              )}
            </div>
          </li>
        ))}
      </ul>
      {open?.kind === 'invite' && <InviteDialog user={open.user} onClose={close} onChanged={load} />}
      {open?.kind === 'edit' && <UserForm user={open.user} onClose={close} onSaved={done} />}
      {open?.kind === 'remove' && <RemoveDialog user={open.user!} onClose={close} onRemoved={done} />}
    </>
  );
}

import { useState } from 'react';
import { changePassword, logout, logoutOthers } from '../api';
import { useAuth } from '../auth';
import { message } from '../format';
import { ActionRow } from './ActionRow';
import { DeviceCodeRow } from './DeviceCode';
import { Dialog } from './Dialog';
import { confirmedPassword, EntryForm, NewPasswordField, text } from './EntryPage';
import { PasswordInput } from './PasswordInput';

function PasswordDialog({ onClose, onChanged }: { onClose: () => void; onChanged: () => void }) {
  const submit = async (data: FormData) => {
    await changePassword(text(data, 'current'), confirmedPassword(data));
    onChanged();
  };
  return (
    <Dialog title="Reset password" onClose={onClose}>
      <div className="text-sm">
        <p className="mb-4 text-muted">This signs out all your other devices.</p>
        <EntryForm button="Reset password" onSubmit={submit} onCancel={onClose}>
          <label className="block">Current password
            <PasswordInput name="current" required autoComplete="current-password" />
          </label>
          <NewPasswordField label="New password" confirm="Confirm new password" />
        </EntryForm>
      </div>
    </Dialog>
  );
}

/** The person who is signed in, also without the rights of an administrator. */
export function Profile() {
  const { user, reload } = useAuth();
  const [resetting, setResetting] = useState(false);
  const [password, setPassword] = useState<string>();
  const [others, setOthers] = useState<{ status?: string; error?: string }>({});
  const [error, setError] = useState<string>();
  return (
    <section className="panel text-sm">
      <header className="flex items-center gap-4 border-b border-line p-5">
        <span aria-hidden className="grid size-12 shrink-0 place-items-center rounded-full bg-accent/15 text-lg font-semibold text-accent">{[...user.name][0]?.toUpperCase()}</span>
        <div className="min-w-0">
          <h2 className="text-base font-semibold break-words">{user.name}</h2>
          <p className="text-muted">{user.admin ? 'Administrator' : 'You can watch the cameras that an administrator chose for you.'}</p>
        </div>
      </header>
      <ul className="divide-y divide-line">
        <ActionRow title="Password" description="A new password signs out all your other devices." status={password}>
          <button type="button" className="btn" onClick={() => { setPassword(undefined); setResetting(true); }}>Reset password</button>
        </ActionRow>
        <DeviceCodeRow />
        <ActionRow title="Other devices" description="Sign out everywhere, except on this device." {...others}>
          <button type="button" className="btn" onClick={() => logoutOthers().then(() => setOthers({ status: 'All other devices are signed out.' }), (e) => setOthers({ error: message(e) }))}>Sign out others</button>
        </ActionRow>
        <ActionRow title="This device" description="You need your password to sign in again." error={error}>
          <button type="button" className="btn" onClick={() => logout().then(reload, (e) => setError(message(e)))}>Sign out</button>
        </ActionRow>
      </ul>
      {resetting && <PasswordDialog onClose={() => setResetting(false)} onChanged={() => { setResetting(false); setPassword('The password is changed.'); }} />}
    </section>
  );
}

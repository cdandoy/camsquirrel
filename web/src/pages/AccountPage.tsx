import { LogOut } from 'lucide-react';
import { useState } from 'react';
import { useParams } from 'react-router';
import { changePassword, logout, logoutOthers } from '../api';
import { useAuth } from '../auth';
import { DeviceCodeButton } from '../components/DeviceCode';
import { EntryForm, NewPasswordField, text } from '../components/EntryPage';
import { Tabs } from '../components/Tabs';
import { message } from '../format';

const tabs = [
  { id: '', label: 'Profile' },
  { id: 'password', label: 'Password' },
];

export function AccountPage() {
  const { tab = '' } = useParams();
  const { user, reload } = useAuth();
  const [saved, setSaved] = useState(0);
  const [result, setResult] = useState<string>();
  return (
    <div className="max-w-4xl space-y-4">
      <h1 className="text-xl font-semibold">Account</h1>
      <Tabs label="Account" base="/account" tabs={tabs} />
      {tab === '' && <section className="panel flex flex-wrap items-center gap-3 p-5 text-sm">
        <div className="mr-auto">
          <h2 className="font-semibold">{user.name}</h2>
          <p className="mt-1 text-muted">{user.admin ? 'Administrator' : 'You can watch the cameras that an administrator chose for you.'}</p>
        </div>
        <DeviceCodeButton />
        <button type="button" className="btn" onClick={() => logoutOthers().then(() => setResult('All other devices are signed out.'), (e) => setResult(message(e)))}>Sign out all other devices</button>
        <button type="button" className="btn" onClick={() => logout().then(reload, (e) => setResult(message(e)))}><LogOut className="size-4" />Sign out</button>
        {result && <p role="status" className="w-full text-muted">{result}</p>}
      </section>}
      {tab === 'password' && <section className="panel p-5 text-sm">
        <h2 className="font-semibold">Password</h2>
        <p className="mt-1 mb-4 text-muted">A change signs out all your other devices.</p>
        <div className="max-w-sm">
          <EntryForm key={saved} button="Change the password" onSubmit={(d) => changePassword(text(d, 'current'), text(d, 'password')).then(() => setSaved((n) => n + 1))}>
            <label className="block">Current password
              <input name="current" type="password" required autoComplete="current-password" className="input mt-1" />
            </label>
            <NewPasswordField label="New password" />
          </EntryForm>
          {saved > 0 && <p role="status" className="mt-3 text-emerald-300">The password is changed.</p>}
        </div>
      </section>}
    </div>
  );
}

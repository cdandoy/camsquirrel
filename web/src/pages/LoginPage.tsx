import { useState } from 'react';
import { login, requestCode, resetPassword } from '../api';
import { CodeField, confirmedPassword, EntryForm, EntryPage, NameField, NewPasswordField, text } from '../components/EntryPage';
import { PasswordInput } from '../components/PasswordInput';

export function LoginPage({ onDone }: { onDone: () => Promise<void> }) {
  const [step, setStep] = useState<'login' | 'forgotten' | 'reset'>('login');
  if (step === 'login') {
    return (
      <EntryPage title="CamSquirrel">
        <EntryForm key="login" button="Sign in" onSubmit={(d) => login(text(d, 'name'), text(d, 'password')).then(onDone)}>
          <NameField />
          <label className="block">Password
            <PasswordInput name="password" required autoComplete="current-password" />
          </label>
        </EntryForm>
        <p className="mt-4 text-center"><button type="button" className="text-accent hover:underline" onClick={() => setStep('forgotten')}>Forgot your password?</button></p>
      </EntryPage>
    );
  }
  return (
    <EntryPage title="Set a new password">
      {step === 'forgotten' ? (
        <EntryForm key="forgotten" button="I can open files on the server" onSubmit={() => requestCode().then(() => setStep('reset'))}>
          <p className="text-muted">The easiest way: ask an administrator for a QR code. It is in their Settings, tab Users.</p>
          <p className="text-muted">Without an administrator, you need access to the files of the server. CamSquirrel writes a code there.</p>
        </EntryForm>
      ) : (
        <EntryForm key="reset" button="Set the password" onSubmit={async (d) => { await resetPassword(text(d, 'name'), confirmedPassword(d), text(d, 'code')); await onDone(); }}>
          <CodeField />
          <NameField autoFocus={false} />
          <NewPasswordField label="New password" confirm="Confirm new password" />
        </EntryForm>
      )}
      <p className="mt-4 text-center"><button type="button" className="text-accent hover:underline" onClick={() => setStep('login')}>Back to the login</button></p>
    </EntryPage>
  );
}

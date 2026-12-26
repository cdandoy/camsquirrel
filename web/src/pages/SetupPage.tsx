import { useState } from 'react';
import { createFirstUser, requestCode } from '../api';
import { CodeField, confirmedPassword, EntryForm, EntryPage, NameField, NewPasswordField, text } from '../components/EntryPage';

/** There is no user yet. */
export function SetupPage({ needsCode, onDone }: { needsCode: boolean; onDone: () => Promise<void> }) {
  const [requested, setRequested] = useState(false);
  return (
    <EntryPage title="Welcome to CamSquirrel">
      {needsCode && !requested ? (
        <EntryForm key="request" button="Write the code" onSubmit={() => requestCode().then(() => setRequested(true))}>
          <p className="text-muted">Nobody has an account yet. The easiest way: open CamSquirrel on the computer where it runs.</p>
          <p className="text-muted">From this device, you need a code. It shows that the server is yours. CamSquirrel writes it to a file of the server.</p>
        </EntryForm>
      ) : (
        <EntryForm key="create" button="Create the account" onSubmit={async (d) => { await createFirstUser(text(d, 'name'), confirmedPassword(d), text(d, 'code') || null); await onDone(); }}>
          <p className="text-muted">Create the first account. It is an administrator, and can add the other users.</p>
          {needsCode && <CodeField />}
          <NameField />
          <NewPasswordField confirm="Confirm password" />
        </EntryForm>
      )}
    </EntryPage>
  );
}

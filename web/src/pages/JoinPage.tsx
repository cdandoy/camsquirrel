import { useEffect, useState } from 'react';
import { completeJoin, joinState, scanJoin, type Join } from '../api';
import { confirmedPassword, EntryForm, EntryPage, NameField, NewPasswordField, text } from '../components/EntryPage';
import { message } from '../format';
import { appUrl, hasApp } from '../qr';

const CLAIM_KEY = 'join-claim';

/** The code works one time, so the scan happens outside of React, which can call an effect twice. */
const token = location.pathname === '/join' ? location.hash.slice(1) : '';
let scanned: Promise<Join> | undefined;
const scan = () => scanned ??= (async () => {
  if (!token) {
    // The page was loaded again.
    const claim = sessionStorage.getItem(CLAIM_KEY);
    if (!claim) throw new Error('Scan the QR code again.');
    return { ...await joinState(claim), claim };
  }
  history.replaceState(null, '', '/join');
  const join = await scanJoin(token);
  sessionStorage.setItem(CLAIM_KEY, join.claim!);
  return join;
})();
// Another code in the same tab changes only the hash.
if (location.pathname === '/join') window.addEventListener('hashchange', () => location.reload());

/** The device of the new user opens this page with the QR code. */
export function JoinPage() {
  const [join, setJoin] = useState<Join>();
  const [claim, setClaim] = useState('');
  const [error, setError] = useState<string>();
  /** On an Android phone, the person may want the app instead. The scan would use up the code. */
  const [here, setHere] = useState(!token || !hasApp);
  const failed = (e: unknown) => setError(message(e));

  useEffect(() => {
    if (here) scan().then((j) => { setClaim(j.claim!); setJoin(j); }, failed);
  }, [here]);

  const waiting = join?.state === 'NAMED' && !error;
  useEffect(() => {
    if (!waiting) return;
    const timer = setInterval(() => joinState(claim).then(setJoin, failed), 1500);
    return () => clearInterval(timer);
  }, [waiting, claim]);

  useEffect(() => {
    if (join?.state !== 'DONE') return;
    sessionStorage.removeItem(CLAIM_KEY);
    location.replace('/');
  }, [join?.state]);

  if (error) return <EntryPage title="This does not work"><p role="alert" className="text-center text-muted">{error}</p></EntryPage>;
  if (!here) {
    return (
      <EntryPage title="Welcome to CamSquirrel">
        <div className="space-y-3">
          <a className="btn btn-primary w-full" href={appUrl(location.href)}>Open in the app</a>
          <button type="button" className="btn w-full" onClick={() => setHere(true)}>Continue in the browser</button>
        </div>
      </EntryPage>
    );
  }
  if (!join || join.state === 'DONE') return null;
  if (waiting) {
    return (
      <EntryPage title={`Welcome, ${join.name}`}>
        <p role="status" className="text-center text-muted">The administrator now chooses what you can see. This page continues by itself.</p>
      </EntryPage>
    );
  }
  const submit = async (d: FormData) => setJoin(await completeJoin(claim, join.kind === 'NEW_USER' ? text(d, 'name') : null, confirmedPassword(d)));
  return join.kind === 'NEW_USER' ? (
    <EntryPage title="Welcome to CamSquirrel">
      <EntryForm button="Continue" onSubmit={submit}>
        <p className="text-muted">Choose the name and the password that you use to sign in.</p>
        <NameField />
        <NewPasswordField confirm="Confirm password" />
      </EntryForm>
    </EntryPage>
  ) : (
    <EntryPage title={`Hello, ${join.name}`}>
      <EntryForm button="Set the password" onSubmit={submit}><NewPasswordField label="New password" confirm="Confirm new password" autoFocus /></EntryForm>
    </EntryPage>
  );
}

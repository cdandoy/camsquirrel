import { EntryPage } from '../components/EntryPage';
import { appUrl } from '../qr';

/** The camera of the phone opened the QR code that is for the app. This page must not use up the code. */
export function DevicePage() {
  return (
    <EntryPage title="Sign in to the app">
      <a className="btn btn-primary w-full" href={appUrl(location.href)}>Open in the app</a>
      <p className="mt-4 text-center text-muted">If nothing happens, open the CamSquirrel app and scan the code there.</p>
    </EntryPage>
  );
}

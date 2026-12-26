import { Smartphone } from 'lucide-react';
import { QRCodeSVG } from 'qrcode.react';
import { useEffect, useState } from 'react';
import { cancelDeviceCode, createDeviceCode, getDeviceCode, type Invite } from '../api';
import { useAuth } from '../auth';
import { message } from '../format';
import { codeUrl } from '../qr';
import { Dialog } from './Dialog';

/** Shows a QR code that signs the mobile app in as this person. */
export function DeviceCodeButton() {
  const { user, reload } = useAuth();
  const [code, setCode] = useState<Invite>();
  const [device, setDevice] = useState<string>();
  const [error, setError] = useState<string>();

  // The password comes first, so the dialog opens only with a code.
  const show = () => {
    setError(undefined);
    setDevice(undefined);
    createDeviceCode().then(setCode, (e) => setError(message(e))).finally(reload);
  };
  const close = () => {
    if (code && !device) cancelDeviceCode(code.id).catch(() => {});
    setCode(undefined);
    setError(undefined);
  };
  useEffect(() => {
    if (!code || device || error) return;
    const timer = setInterval(() => getDeviceCode(code.id).then((s) => s.device && setDevice(s.device), (e) => setError(message(e))), 1000);
    return () => clearInterval(timer);
  }, [code, device, error]);

  const url = code && codeUrl('device', code);
  return (
    <>
      <button type="button" className="btn" onClick={show}><Smartphone className="size-4" />Sign in on a mobile device</button>
      {error && !code && <p role="alert" className="w-full text-red-300">{error}</p>}
      {url && (
        <Dialog title="Sign in on a mobile device" onClose={close}>
          <div className="text-sm">
            {device ? (
              <>
                <p role="status"><strong>{device}</strong> is now signed in as {user.name}.</p>
                <p className="mt-2 text-muted">Not your device? Use “Sign out all other devices” on this page.</p>
              </>
            ) : error ? <p role="alert" className="text-red-300">{error}</p> : (
              <div className="text-center">
                <p>In the CamSquirrel app, tap “Scan QR code”.</p>
                <div className="mx-auto my-4 w-fit rounded-xl bg-white p-4"><QRCodeSVG value={url} size={224} title="QR code" /></div>
                <p className="hint">The phone must be in the same network, at {new URL(url).host}. The code works one time, for 2 minutes.</p>
              </div>
            )}
            <footer className="mt-5 flex justify-end gap-2">
              {error && <button type="button" className="btn btn-primary" onClick={show}>New QR code</button>}
              <button type="button" className={device ? 'btn btn-primary' : 'btn'} onClick={close}>{device ? 'Done' : 'Close'}</button>
            </footer>
          </div>
        </Dialog>
      )}
    </>
  );
}

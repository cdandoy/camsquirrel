import { VideoOff } from 'lucide-react';
import { retryLogin, type Camera } from '../api';
import { useAuth } from '../auth';
import { useStatus } from '../status';

/** Replaces the picture of a camera that does not send video, and says why. */
export function NoPicture({ camera }: { camera: Camera }) {
  const { refresh } = useStatus();
  const { admin } = useAuth().user;
  const retryAt = camera.loginRetryAt ?? 0;
  // The server uses a very distant time during an attempt.
  const waiting = retryAt < Date.now() + 86_400_000;
  return (
    <div className="flex h-full flex-col items-center justify-center gap-2 p-4 text-center text-sm">
      <VideoOff className="size-8 text-muted" aria-hidden />
      {camera.state === 'DISABLED' && <p>This camera is off.</p>}
      {camera.state === 'OFFLINE' && <p>The camera does not answer. Check its address and the network.</p>}
      {camera.state === 'LOGIN_REFUSED' && (
        <>
          <p>The camera refused the username or the password.</p>
          <p className="text-muted">{waiting ? `Next attempt at ${new Date(retryAt).toLocaleTimeString()}` : 'Trying now…'}</p>
          {admin && <button type="button" className="btn group-data-full/live:hidden" disabled={!waiting}
            onClick={() => retryLogin(camera.id).then(refresh, refresh)}>Try now</button>}
        </>
      )}
    </div>
  );
}

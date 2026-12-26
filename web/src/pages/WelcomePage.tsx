import { Camera as CameraIcon, History } from 'lucide-react';
import { useState, type FormEvent, type ReactNode } from 'react';
import { Link, useParams } from 'react-router';
import { editCamera, type Camera } from '../api';
import { CameraStateBadge } from '../components/CameraStateBadge';
import { PasswordInput } from '../components/PasswordInput';
import { RestoreForm, useRecovery } from '../components/Recovery';
import { RemoteStorageForm } from '../components/RemoteStorageForm';
import { message } from '../format';
import { useStatus } from '../status';

/** After the first account: an empty installation, or the one of a lost computer. */
export function WelcomePage() {
  const { choice } = useParams();
  if (choice === 'restore') return <RestoreSteps />;
  const card = 'panel block p-5 transition hover:border-accent';
  return (
    <div className="max-w-4xl space-y-4">
      <h1 className="text-xl font-semibold">Welcome to CamSquirrel</h1>
      <div className="grid gap-4 sm:grid-cols-2">
        <Link to="/cameras" className={card}>
          <CameraIcon className="size-7 text-accent" aria-hidden />
          <h2 className="mt-3 font-semibold">New installation</h2>
          <p className="mt-1 text-sm text-muted">Start by adding your cameras.</p>
        </Link>
        <Link to="/welcome/restore" className={card}>
          <History className="size-7 text-accent" aria-hidden />
          <h2 className="mt-3 font-semibold">Restore from a lost computer</h2>
          <p className="mt-1 text-sm text-muted">Get your cameras and recordings back from S3. You need the recovery code.</p>
        </Link>
      </div>
    </div>
  );
}

function Step({ number, title, description, open, children }: { number: number; title: string; description: string; open: boolean; children?: ReactNode }) {
  return (
    <section className={`panel p-5 ${open ? '' : 'opacity-60'}`}>
      <h2 className="flex items-center gap-3 font-semibold">
        <span className={`grid size-6 shrink-0 place-items-center rounded-full text-sm ${open ? 'bg-accent text-teal-950' : 'bg-raised text-muted'}`}>{number}</span>{title}
      </h2>
      <p className="mt-1 text-sm text-muted">{description}</p>
      {open && <div className="mt-4">{children}</div>}
    </section>
  );
}

function RestoreSteps() {
  const { cameras = [], system, refresh } = useStatus();
  const { recovery, setRecovery, error } = useRecovery();
  const state = recovery?.restore;
  const store = !!system?.remote?.enabled;
  return (
    <div className="max-w-4xl space-y-4">
      <h1 className="text-xl font-semibold">Restore from a lost computer</h1>
      <Step number={1} open title="The S3 bucket" description="The same bucket and folder as on the lost computer.">
        <RemoteStorageForm />
      </Step>
      <Step number={2} open={store} title="The recovery code" description="You copied it from the lost computer, for example to a password manager.">
        {state?.done ? (
          <p role="status" className="text-sm text-emerald-300">Restored: {state.recordings.toLocaleString()} recordings and {state.cameras} {state.cameras === 1 ? 'camera' : 'cameras'}.</p>
        ) : state?.running ? (
          <p role="status" className="text-sm text-muted">Restoring: {state.recordings.toLocaleString()} of {state.found.toLocaleString()}</p>
        ) : (
          <RestoreForm onStarted={setRecovery} />
        )}
        {(error ?? state?.error) && <p role="alert" className="mt-3 text-sm text-red-300">{error ?? state?.error}</p>}
      </Step>
      <Step number={3} open={!!state?.done} title="The camera passwords" description="They are never stored on S3. A camera records again when you connect it.">
        <ul className="divide-y divide-line">
          {cameras.filter((c) => !c.readOnly).map((c) => <CameraLogin key={c.id} camera={c} onSaved={refresh} />)}
        </ul>
        <Link to="/" className="btn btn-primary mt-4">Finish</Link>
      </Step>
    </div>
  );
}

function CameraLogin({ camera: c, onSaved }: { camera: Camera; onSaved: () => void }) {
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  function connect(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const password = String(new FormData(event.currentTarget).get('password') ?? '');
    setBusy(true);
    setError(undefined);
    editCamera(c.id, {
      name: c.name, host: c.host, port: c.port, path: c.path, username: c.username ?? null, password: password || null, enabled: true,
      motionPath: c.motionPath ?? null, sensitivity: c.sensitivity, recordMode: c.recordMode, record: c.record, recordSound: c.recordSound,
    }).then(onSaved, (e) => setError(message(e))).finally(() => setBusy(false));
  }
  // The store had only its recordings.
  const known = c.host !== 'unknown';
  return (
    <li className="py-3 text-sm">
      <form onSubmit={connect} className="flex flex-wrap items-center gap-x-4 gap-y-2" autoComplete="off">
        <div className="min-w-40 grow">
          <p className="font-medium">{c.name}</p>
          <p className="text-muted">{known ? c.host : 'Only its recordings are known. Edit it on the page Cameras to use it again.'}</p>
        </div>
        <CameraStateBadge state={c.state} />
        {known && c.username && (
          <PasswordInput name="password" required aria-label={`Password of ${c.name}`} placeholder={`Password of ${c.username}`} autoComplete="new-password" className="w-56" />
        )}
        {known && <button type="submit" className="btn" disabled={busy}>Connect</button>}
      </form>
      {error && <p role="alert" className="mt-2 text-red-300">{error}</p>}
    </li>
  );
}

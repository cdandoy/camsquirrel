import { useEffect, useState, type FormEvent, type ReactNode } from 'react';
import { useParams } from 'react-router';
import { getLiveSettings, getRecognition, getRetention, setLiveSettings, setRecognition, setRetention, type Corner, type Retention } from '../api';
import { useAuth } from '../auth';
import { DailyVolumes } from '../components/DailyVolumes';
import { Profile } from '../components/Profile';
import { RecoveryPanel } from '../components/Recovery';
import { RemoteStorageForm } from '../components/RemoteStorageForm';
import { Tabs } from '../components/Tabs';
import { UploadRulesForm } from '../components/UploadRulesForm';
import { UserList } from '../components/UserList';
import { formatBytes, message } from '../format';
import { useStatus } from '../status';

function Section({ title, description, children }: { title: string; description: string; children: ReactNode }) {
  return (
    <section className="panel p-5">
      <h2 className="font-semibold">{title}</h2>
      <p className="mt-1 mb-4 text-sm text-muted">{description}</p>
      {children}
    </section>
  );
}

function RetentionForm() {
  const { system } = useStatus();
  const [saved, setSaved] = useState<Retention>();
  const [value, setValue] = useState<Retention>();
  const [result, setResult] = useState<{ ok: boolean; text: string }>();

  useEffect(() => {
    getRetention().then((r) => { setSaved(r); setValue(r); }, (e) => setResult({ ok: false, text: message(e) }));
  }, []);
  if (!saved || !value) return result ? <p className="text-sm text-red-300">{result.text}</p> : null;

  const shorter = value.fullHours < saved.fullHours || value.localDays < saved.localDays || value.remoteDays < saved.remoteDays;
  const changed = value.fullHours !== saved.fullHours || value.localDays !== saved.localDays || value.remoteDays !== saved.remoteDays;

  function save(event: FormEvent) {
    event.preventDefault();
    setRetention(value!).then(
      (r) => { setSaved(r); setValue(r); setResult({ ok: true, text: 'Saved.' }); },
      (e) => setResult({ ok: false, text: message(e) }));
  }

  const field = (name: keyof Retention, label: string, hint: string, unit = 'days', max = 3650) => (
    <label className="text-sm">{label}
      <span className="mt-1 flex items-center gap-2">
        <input type="number" required min={1} max={max} className="input w-28" value={value[name] || ''}
          onChange={(e) => { setValue({ ...value, [name]: e.target.valueAsNumber || 0 }); setResult(undefined); }} />
        {unit}
      </span>
      <p className="hint">{hint}</p>
    </label>
  );

  return (
    <form onSubmit={save}>
      <div className="grid gap-5 sm:grid-cols-3">
        {field('fullHours', 'Without motion, on the local disk', 'For the cameras that keep only motion.', 'hours', 168)}
        {field('localDays', 'On the local disk', 'Longer if a recording still waits for its upload.')}
        {system?.remote && field('remoteDays', 'On S3', 'Used when the local copy is gone.')}
      </div>
      {shorter && <p className="mt-4 text-sm text-amber-300">Older recordings are deleted a few seconds after you save. This cannot be undone.</p>}
      <div className="mt-4 flex items-center gap-3">
        <button type="submit" className="btn btn-primary" disabled={!changed}>Save</button>
        {result && <span role="status" className={`text-sm ${result.ok ? 'text-emerald-300' : 'text-red-300'}`}>{result.text}</span>}
      </div>
    </form>
  );
}

const corners: Record<Corner, [string, string]> = {
  TOP_LEFT: ['Top left', 'top-1.5 left-1.5'],
  TOP_RIGHT: ['Top right', 'top-1.5 right-1.5'],
  BOTTOM_LEFT: ['Bottom left', 'bottom-1.5 left-1.5'],
  BOTTOM_RIGHT: ['Bottom right', 'right-1.5 bottom-1.5'],
};

/** A small picture: a click on a corner saves it. */
function NamePosition() {
  const [value, setValue] = useState<Corner>();
  const [error, setError] = useState<string>();
  const failed = (e: unknown) => setError(message(e));
  useEffect(() => { getLiveSettings().then((s) => setValue(s.namePosition), failed); }, []);
  const save = (namePosition: Corner) => setLiveSettings({ namePosition }).then((s) => { setValue(s.namePosition); setError(undefined); }, failed);
  return (
    <>
      <div role="radiogroup" aria-label="Position of the camera names" className="relative aspect-video w-72 max-w-full rounded-lg border border-line bg-page text-xs">
        {(Object.keys(corners) as Corner[]).map((c) => (
          <button key={c} type="button" role="radio" aria-checked={value === c} onClick={() => save(c)}
            className={`absolute rounded-md px-3 py-2 ${corners[c][1]} ${value === c ? 'bg-accent font-medium text-teal-950' : 'bg-raised text-muted hover:text-slate-100'}`}>{corners[c][0]}</button>
        ))}
      </div>
      {error && <p role="alert" className="mt-3 text-sm text-red-300">{error}</p>}
    </>
  );
}

const intervals: [number, string][] = [[1, 'Every second'], [2, 'Every 2 seconds'], [5, 'Every 5 seconds'], [0, 'Only the photos (every 10 seconds)']];

/** A choice is saved at once. */
function RecognitionInterval() {
  const [value, setValue] = useState<number>();
  const [error, setError] = useState<string>();
  const failed = (e: unknown) => setError(message(e));
  useEffect(() => { getRecognition().then((s) => setValue(s.intervalSeconds), failed); }, []);
  const save = (intervalSeconds: number) => setRecognition({ intervalSeconds }).then((s) => { setValue(s.intervalSeconds); setError(undefined); }, failed);
  return (
    <>
      <label className="block max-w-xs text-sm">Look at each motion
        <select className="input mt-1" disabled={value === undefined} value={value ?? 1} onChange={(e) => save(Number(e.target.value))}>
          {intervals.map(([seconds, label]) => <option key={seconds} value={seconds}>{label}</option>)}
        </select>
        <p className="hint">More often finds more, and uses more CPU.</p>
      </label>
      {error && <p role="alert" className="mt-3 text-sm text-red-300">{error}</p>}
    </>
  );
}

function StorageInfo() {
  const { system } = useStatus();
  if (!system) return null;
  const used = 100 - Math.round((system.diskFree / system.diskTotal) * 100);
  return (
    <dl className="text-sm">
      <div>
        <dt className="sr-only">Folder</dt>
        <dd className="break-all text-muted">{system.dataDir}</dd>
        <dd className="mt-3 h-2 overflow-hidden rounded bg-raised"><div className="h-full bg-accent" style={{ width: `${used}%` }} /></dd>
        <dd className="mt-2">{formatBytes(system.recordingBytes)} of recordings, {formatBytes(system.diskFree)} free of {formatBytes(system.diskTotal)}</dd>
      </div>
    </dl>
  );
}

const tabs = [
  { id: '', label: 'Profile' },
  { id: 'recordings', label: 'Recordings' },
  { id: 'remote', label: 'Remote storage' },
  { id: 'motion', label: 'Motion' },
  { id: 'live', label: 'Live view' },
  { id: 'users', label: 'Users' },
];

/** Forms on the left, the storage on the right. On a narrow page, the storage comes last. */
function Columns({ children, side }: { children: ReactNode; side: ReactNode }) {
  return (
    <div className="grid gap-4 xl:grid-cols-[minmax(0,56rem)_minmax(24rem,1fr)]">
      <div className="min-w-0 space-y-4">{children}</div>
      <div className="min-w-0 xl:sticky xl:top-0 xl:self-start">{side}</div>
    </div>
  );
}

function AdminTab({ tab }: { tab: string }) {
  return (
    <>
      {tab === 'recordings' && (
        <Columns side={
          <Section title="Local disk" description="The folder is set in the configuration file of the server.">
            <StorageInfo />
            <h3 className="mt-6 text-sm font-semibold">Daily volume</h3>
            <p className="mt-1 mb-6 text-sm text-muted">The size of the recordings of each day that are still on the disk.</p>
            <DailyVolumes store="LOCAL" />
          </Section>
        }>
          <Section title="Retention" description="How long the recordings are kept. Each place has its own limit.">
            <RetentionForm />
          </Section>
        </Columns>
      )}
      {tab === 'remote' && (
        <Columns side={
          <Section title="Daily volume" description="The size of the recordings of each day that are on S3, for the last 30 days.">
            <DailyVolumes store="REMOTE" />
          </Section>
        }>
          <Section title="S3" description="A second copy of the recordings, on AWS S3 or a compatible store. CamSquirrel encrypts it, and plays it when the local copy is gone. Before it saves, it tests the store with a small file.">
            <RemoteStorageForm />
          </Section>
          <Section title="What to upload" description="Less footage on S3 costs less. Everything stays on the local disk for its normal retention.">
            <UploadRulesForm />
          </Section>
          <Section title="Recovery" description="The recordings on S3 are encrypted with a key that only this computer has. The recovery code is a copy of it: without the code, nobody can read them after the loss of this computer.">
            <RecoveryPanel />
          </Section>
        </Columns>
      )}
      {tab === 'motion' && (
        <Section title="People, pets and cars" description="CamSquirrel looks for them only while there is motion, on this computer. When it finds one that the photos do not show yet, it adds a photo of that moment.">
          <RecognitionInterval />
        </Section>
      )}
      {tab === 'live' && (
        <Section title="Camera names" description="Choose a corner where your cameras do not write the time. This applies to all users.">
          <NamePosition />
        </Section>
      )}
      {tab === 'users' && <UserList />}
    </>
  );
}

/** Everybody has a profile. The other tabs are for administrators: the server refuses the requests of the others anyway. */
export function SettingsPage() {
  const { tab = '' } = useParams();
  const { admin } = useAuth().user;
  return (
    <div className={`space-y-4 ${tab === 'recordings' || tab === 'remote' ? 'max-w-7xl' : 'max-w-4xl'}`}>
      <h1 className="text-xl font-semibold">Settings</h1>
      <Tabs label="Settings" base="/settings" tabs={admin ? tabs : tabs.slice(0, 1)} />
      {tab === '' ? <Profile /> : admin ? <AdminTab tab={tab} /> : <p className="text-sm text-muted">Only an administrator can open this page.</p>}
    </div>
  );
}

import { useEffect, useState, type FormEvent } from 'react';
import { getRemoteStorage, setRemoteStorage, type RemoteStorage, type RemoteStorageInput } from '../api';
import { formatBytes, message } from '../format';
import { useStatus } from '../status';
import { PasswordInput } from './PasswordInput';
import { Switch } from './Switch';

const REFRESH_MS = 5000;

/** Nobody opens this form to configure a store without using it. */
const inputOf = (s: RemoteStorage): RemoteStorageInput => ({
  enabled: s.enabled || s.bucket === '', endpoint: s.endpoint ?? '', region: s.region, bucket: s.bucket, prefix: s.prefix, accessKey: s.accessKey ?? '', secretKey: '', profile: s.profile ?? null, pathStyle: s.pathStyle, lock: s.lock,
});

const photos = (n: number) => `${n.toLocaleString()} photo${n === 1 ? '' : 's'}`;
const recordings = (n: number) => `${n.toLocaleString()} recording${n === 1 ? '' : 's'}`;
/** As the server compares them. */
const place = (s: { endpoint?: string | null; bucket: string; prefix: string }) =>
  [(s.endpoint ?? '').trim().replace(/\/+$/, ''), s.bucket.trim(), s.prefix.trim().replace(/^\/+|\/+$/g, '')].join(' ');

export function RemoteStorageForm() {
  const { system } = useStatus();
  const [saved, setSaved] = useState<RemoteStorage>();
  const [value, setValue] = useState<RemoteStorageInput>();
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState<{ ok: boolean; text: string }>();

  useEffect(() => {
    let current = true;
    const load = () => getRemoteStorage().then((s) => {
      if (!current) return;
      setSaved(s);
      setValue((v) => v ?? inputOf(s)); // Keeps what the user is typing.
    }, (e) => current && setResult({ ok: false, text: message(e) }));
    load();
    const timer = setInterval(load, REFRESH_MS);
    return () => { current = false; clearInterval(timer); };
  }, []);
  if (!saved || !value) return result ? <p role="alert" className="text-sm text-red-300">{result.text}</p> : null;

  const set = (change: Partial<RemoteStorageInput>) => { setValue({ ...value, ...change }); setResult(undefined); };
  const changed = JSON.stringify(value) !== JSON.stringify(inputOf(saved));
  const moved = saved.bucket !== '' && place(value) !== place(saved);
  const known = saved.stored + saved.waiting + saved.photos + saved.photosWaiting > 0;

  function save(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setResult(undefined);
    setRemoteStorage(value!).then(
      (s) => { setSaved(s); setValue(inputOf(s)); setResult({ ok: true, text: s.enabled ? 'The store works. Saved.' : 'Saved.' }); },
      (e) => setResult({ ok: false, text: message(e) })).finally(() => setBusy(false));
  }

  const field = (name: 'endpoint' | 'region' | 'bucket' | 'prefix' | 'accessKey', label: string, hint: string, more: object = {}) => (
    <label className="text-sm">{label}
      <input className="input mt-1" value={value[name]} onChange={(e) => set({ [name]: e.target.value })} autoComplete="off" spellCheck={false} {...more} />
      <p className="hint">{hint}</p>
    </label>
  );

  return (
    <form onSubmit={save}>
      <div className="mb-5 flex items-center gap-3 text-sm">
        <div><Switch on={value.enabled} label="Upload recordings to S3" onChange={(enabled) => set({ enabled })} /></div>
        Upload recordings to S3
      </div>
      <div className="grid gap-5 sm:grid-cols-2">
        {field('bucket', 'Bucket', 'The bucket must already exist.', { required: true })}
        {field('region', 'Region', 'For example us-east-1.', { required: true })}
        {field('endpoint', 'Endpoint', 'Empty for AWS.', { placeholder: 'https://s3.example.com' })}
        {field('prefix', 'Folder', 'Optional, inside the bucket.')}
        <label className="text-sm">Sign in with
          <select className="input mt-1" value={value.profile === null ? 'key' : 'profile'}
            onChange={(e) => set({ profile: e.target.value === 'key' ? null : saved.profile ?? '' })}>
            <option value="key">Access key</option>
            <option value="profile">AWS profile</option>
          </select>
          <p className="hint">{value.profile === null ? 'A permanent key, for any store.' : 'For temporary AWS credentials.'}</p>
        </label>
        {value.profile !== null && (
          <label className="text-sm">Profile
            <select className="input mt-1" required value={value.profile} onChange={(e) => set({ profile: e.target.value })}>
              <option value="" disabled>Choose a profile</option>
              {[...new Set([...saved.profiles, ...(saved.profile ? [saved.profile] : [])])].map((p) => <option key={p}>{p}</option>)}
            </select>
            <p className="hint">{saved.profiles.length ? 'From the AWS configuration of the server.' : 'The server has no AWS profile yet.'}</p>
          </label>
        )}
        {value.profile === null && <span className="hidden sm:block" />}
        {value.profile === null && field('accessKey', 'Access key', 'It needs to read, write and delete in the bucket.', { required: true })}
        {value.profile === null && (
          <label className="text-sm">Secret key
            <PasswordInput value={value.secretKey} onChange={(e) => set({ secretKey: e.target.value })} autoComplete="new-password" />
            <p className="hint">{saved.hasSecretKey ? 'Empty: the stored key stays.' : 'It is stored encrypted.'}</p>
          </label>
        )}
      </div>
      <label className="mt-5 flex items-center gap-2 text-sm">
        <input type="checkbox" className="accent-accent" checked={value.pathStyle} onChange={(e) => set({ pathStyle: e.target.checked })} />
        Bucket name in the path of the address (many stores other than AWS need this)
      </label>

      <label className="mt-3 flex items-center gap-2 text-sm">
        <input type="checkbox" className="accent-accent" checked={value.lock} onChange={(e) => set({ lock: e.target.checked })} />
        Object Lock: nobody can delete a recording before the end of its retention
      </label>
      {value.lock && !saved.lock && (
        <p className="mt-2 text-sm text-amber-300">
          Not even you or CamSquirrel can delete the new recordings on S3 earlier: not with a shorter retention, and not if you remove the camera. You pay for them until then. The bucket needs Object Lock too.
        </p>
      )}
      {!value.lock && saved.lock && <p className="mt-2 text-sm text-amber-300">The recordings that are locked stay locked. The new ones are not.</p>}

      {moved && known && (
        <p className="mt-4 text-sm text-amber-300">
          This is another place. {recordings(saved.stored - saved.onlyRemote + saved.waiting)} that are still on the local disk will be uploaded there.{' '}
          {saved.onlyRemote > 0 && `${recordings(saved.onlyRemote)} exist only at the old place: CamSquirrel can no longer play them. `}
          Nothing is deleted at the old place, now or later.
        </p>
      )}
      {saved.enabled && !value.enabled && (
        <p className="mt-4 text-sm text-amber-300">
          New recordings stay only on the local disk{saved.waiting > 0 && `, and so do the ${recordings(saved.waiting)} that wait for their upload`}.
          {!moved && ' Those already on S3 can still be played until their retention ends.'}
        </p>
      )}
      {!saved.enabled && value.enabled && <p className="mt-4 text-sm text-muted">Only new recordings are uploaded.</p>}

      <div className="mt-4 flex items-center gap-3">
        <button type="submit" className="btn btn-primary" disabled={!changed || busy}>{busy ? 'Testing the store…' : value.enabled ? 'Test and save' : 'Save'}</button>
        {result && <span role={result.ok ? 'status' : 'alert'} className={`text-sm ${result.ok ? 'text-emerald-300' : 'text-red-300'}`}>{result.text}</span>}
      </div>

      {(saved.enabled || known) && (
        <div className="mt-5 border-t border-line pt-4 text-sm">
          <p>{recordings(saved.stored)}{saved.photos > 0 && ` and ${photos(saved.photos)}`} on S3{system?.remote && `, ${formatBytes(system.remote.recordingBytes)}`}</p>
          {saved.enabled && <p className="mt-1 text-muted">{saved.waiting || saved.photosWaiting
            ? `Waiting for the upload: ${[saved.waiting && recordings(saved.waiting), saved.photosWaiting && photos(saved.photosWaiting)].filter(Boolean).join(' and ')}`
            : 'Nothing waits for its upload'}</p>}
          {saved.enabled && saved.undecided > 0 && <p className="mt-1 text-muted">Waiting for the recognition of people: {recordings(saved.undecided)}</p>}
          {saved.enabled && saved.error && <p role="alert" className="mt-1 break-words text-red-300">The last upload failed: {saved.error}</p>}
        </div>
      )}
    </form>
  );
}

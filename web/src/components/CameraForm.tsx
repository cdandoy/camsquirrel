import { useRef, useState, type FormEvent } from 'react';
import { addCamera, editCamera, testCamera, type Camera, type CameraInput, type RecordMode, type Sensitivity } from '../api';
import { message } from '../format';

/** Adds a camera, or edits the given one. `onClose`: only in a dialog. */
export function CameraForm({ camera, onClose, onSaved }: { camera?: Camera; onClose?: () => void; onSaved: () => void }) {
  const [error, setError] = useState<string>();
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState(false);
  const [test, setTest] = useState<{ works: boolean; message: string } | 'running'>();
  const form = useRef<HTMLFormElement>(null);
  /** A change makes the result of a running test useless. */
  const version = useRef(0);
  const [sensitivity, setSensitivity] = useState<Sensitivity>(camera?.sensitivity ?? 'MEDIUM');

  function read(): CameraInput {
    const data = new FormData(form.current!);
    const text = (name: string) => String(data.get(name) ?? '').trim();
    return {
      name: text('name'),
      host: text('host'),
      port: Number(text('port')),
      path: text('path'),
      username: text('username') || null,
      password: String(data.get('password') ?? '') || null,
      enabled: data.has('enabled'),
      motionPath: text('motionPath') || null,
      sensitivity,
      record: data.has('record'),
      recordSound: data.has('recordSound'),
      // The list is disabled, and has no value, when the detection is off.
      recordMode: (text('recordMode') || 'ALL') as RecordMode,
    };
  }

  function changed() {
    version.current++;
    setTest(undefined);
    setSaved(false);
  }

  async function runTest() {
    // The name is not necessary for a test.
    const invalid = [...form.current!.querySelectorAll('input')].find((i) => i.name !== 'name' && !i.checkValidity());
    if (invalid) return void invalid.reportValidity();
    const tested = ++version.current;
    setTest('running');
    setError(undefined);
    const result = await testCamera(read(), camera?.id).catch((e) => ({ works: false, message: message(e) }));
    if (version.current === tested) setTest(result);
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const input = read();
    setSaving(true);
    setError(undefined);
    try {
      await (camera ? editCamera(camera.id, input) : addCamera(input));
      setSaved(true);
      // The next save keeps the password that is now stored.
      form.current?.querySelectorAll<HTMLInputElement>('input[type=password]').forEach((i) => { i.value = ''; });
      onSaved();
    } catch (e) {
      setError(message(e));
    }
    setSaving(false);
  }

  return (
    <form ref={form} onSubmit={save} onChange={changed} className="grid grid-cols-3 gap-4 text-sm" autoComplete="off">
      <label className="col-span-3">Name
        <input name="name" required maxLength={60} defaultValue={camera?.name} className="input mt-1" />
      </label>
      <label className="col-span-2">Address
        <input name="host" required defaultValue={camera?.host} placeholder="192.168.1.50" className="input mt-1" />
      </label>
      <label>RTSP port
        <input name="port" type="number" required min={1} max={65535} defaultValue={camera?.port ?? 554} className="input mt-1" />
      </label>
      <label className="col-span-3">Stream path
        <input name="path" defaultValue={camera?.path ?? '/stream1'} className="input mt-1" />
        <p className="hint">Tapo: /stream1 is high quality, /stream2 is low quality.</p>
      </label>
      <label className="col-span-3 sm:col-span-1">Username
        <input name="username" defaultValue={camera?.username ?? ''} className="input mt-1" autoComplete="off" />
      </label>
      <label className="col-span-3 sm:col-span-2">Password
        <input name="password" type="password" className="input mt-1" autoComplete="new-password"
          placeholder={camera?.hasPassword ? 'Unchanged' : ''} />
      </label>
      <p className="hint col-span-3 -mt-3">This is the login of the camera itself, not of your Tapo account.</p>
      <label className="col-span-3 sm:col-span-1">Motion detection
        <select value={sensitivity} onChange={(e) => setSensitivity(e.target.value as Sensitivity)} className="input mt-1">
          <option value="OFF">Off</option>
          <option value="LOW">Low sensitivity</option>
          <option value="MEDIUM">Medium sensitivity</option>
          <option value="HIGH">High sensitivity</option>
        </select>
      </label>
      <label className="col-span-3 sm:col-span-2">Keep
        <select key={String(sensitivity === 'OFF')} name="recordMode" disabled={sensitivity === 'OFF'} className="input mt-1 disabled:opacity-50"
          defaultValue={sensitivity === 'OFF' ? 'ALL' : camera?.recordMode ?? 'MOTION'}>
          <option value="ALL">All recordings</option>
          <option value="MOTION">Only recordings with motion</option>
        </select>
        <p className="hint">Recordings without motion stay for the time set in Settings.</p>
      </label>
      <label className="col-span-3">Stream path for the motion detection
        <input name="motionPath" defaultValue={camera ? camera.motionPath ?? '' : '/stream2'} className="input mt-1" />
        <p className="hint">A low-quality stream uses less CPU. If empty, the detection uses the recorded stream.</p>
      </label>
      <label className="col-span-3 flex items-center gap-2">
        <input name="enabled" type="checkbox" defaultChecked={camera?.enabled ?? true} className="size-4 accent-accent" />
        Connect
      </label>
      <div className="col-span-3 -mt-2">
        <label className="flex items-center gap-2">
          <input name="record" type="checkbox" defaultChecked={camera?.record ?? true} className="size-4 accent-accent" />
          Record
        </label>
        <p className="hint">If off, Live and the motion detection still work, but without video and photos of the motions.</p>
      </div>
      <div className="col-span-3 -mt-2">
        <label className="flex items-center gap-2">
          <input name="recordSound" type="checkbox" defaultChecked={camera?.recordSound ?? true} className="size-4 accent-accent" />
          Record sound
        </label>
        <p className="hint">If off, you can still listen in Live.</p>
      </div>
      {error && <p role="alert" className="col-span-3 text-red-300">{error}</p>}
      {test && (
        <p role="status" className={`col-span-3 ${test === 'running' ? 'text-muted' : test.works ? 'text-emerald-300' : 'text-red-300'}`}>
          {test === 'running' ? 'Testing…' : test.message}
        </p>
      )}
      {saved && <p role="status" className="col-span-3 text-emerald-300">Saved.</p>}
      <div className="col-span-3 flex gap-2">
        <button type="button" className="btn mr-auto" onClick={runTest} disabled={test === 'running'}>Test</button>
        {onClose && <button type="button" className="btn" onClick={onClose}>Cancel</button>}
        <button type="submit" className="btn btn-primary" disabled={saving}>{camera ? 'Save' : 'Add'}</button>
      </div>
    </form>
  );
}

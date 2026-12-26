import { useEffect, useState, type FormEvent } from 'react';
import { getUploadRules, setUploadRules, type UploadRules } from '../api';
import { message } from '../format';

const SECONDS = [2, 5, 10, 30, 60];
const same = (a: UploadRules, b: UploadRules) => a.video === b.video && a.photos === b.photos && a.photoSeconds === b.photoSeconds && a.onlyPeople === b.onlyPeople;

/** What goes to the remote storage. */
export function UploadRulesForm() {
  const [saved, setSaved] = useState<UploadRules>();
  const [value, setValue] = useState<UploadRules>();
  const [result, setResult] = useState<{ ok: boolean; text: string }>();
  useEffect(() => {
    getUploadRules().then((r) => { setSaved(r); setValue(r); }, (e) => setResult({ ok: false, text: message(e) }));
  }, []);
  if (!saved || !value) return result ? <p role="alert" className="text-sm text-red-300">{result.text}</p> : null;

  const set = (change: Partial<UploadRules>) => { setValue({ ...value, ...change }); setResult(undefined); };
  function save(event: FormEvent) {
    event.preventDefault();
    setUploadRules(value!).then(
      (r) => { setSaved(r); setValue(r); setResult({ ok: true, text: 'Saved.' }); },
      (e) => setResult({ ok: false, text: message(e) }));
  }

  return (
    <form onSubmit={save} className="text-sm">
      <fieldset className="space-y-3">
        <legend className="sr-only">What to upload</legend>
        <label className="flex items-center gap-2">
          <input type="radio" name="content" className="accent-accent" checked={value.video} onChange={() => set({ video: true })} />Video
        </label>
        {value.video && (
          <label className="ml-6 flex items-center gap-2">
            <input type="checkbox" className="accent-accent" checked={value.photos} onChange={(e) => set({ photos: e.target.checked })} />
            Also upload the photos, so that a restore finds them again
          </label>
        )}
        <label className="flex items-center gap-2">
          <input type="radio" name="content" className="accent-accent" checked={!value.video} onChange={() => set({ video: false })} />Photos only
        </label>
        {!value.video && (
          <div className="ml-6">
            <label className="flex items-center gap-2">For each camera, at most one every
              <select className="input w-auto" value={value.photoSeconds} onChange={(e) => set({ photoSeconds: Number(e.target.value) })}>
                {SECONDS.map((s) => <option key={s} value={s}>{s} seconds</option>)}
              </select>
            </label>
            <p className="hint">The first photo with a person is always uploaded.</p>
            <p className="mt-2 text-amber-300">
              Without the local video, there is no movement, no sound and no full resolution. Something short can fall between two photos.
            </p>
          </div>
        )}
      </fieldset>

      <label className="mt-5 flex items-center gap-2 border-t border-line pt-4">
        <input type="checkbox" className="accent-accent" checked={value.onlyPeople} onChange={(e) => set({ onlyPeople: e.target.checked })} />
        Only when a person is detected
      </label>
      {value.onlyPeople && (
        <>
          <p className="hint">
            The whole motion is uploaded, with some seconds before and after it. The remote copy comes a little later: when a person is found, or after the motion.
            The recognition can miss a person: that footage is then only on the local disk. A camera without motion detection uploads everything.
          </p>
          {saved.recognitionOff
            ? <p role="alert" className="mt-2 text-amber-300">This filter is not active, and everything is uploaded. {saved.recognitionError}</p>
            : saved.recognitionError && <p role="alert" className="mt-2 text-amber-300">The recognition has a problem. The motions that it cannot analyze are uploaded. {saved.recognitionError}</p>}
        </>
      )}
      <p className="hint">A change applies only to new footage.</p>
      <div className="mt-4 flex items-center gap-3">
        <button type="submit" className="btn btn-primary" disabled={same(value, saved)}>Save</button>
        {result && <span role={result.ok ? 'status' : 'alert'} className={result.ok ? 'text-emerald-300' : 'text-red-300'}>{result.text}</span>}
      </div>
    </form>
  );
}

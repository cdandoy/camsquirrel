import { useEffect, useState } from 'react';
import { getDailyVolumes, getRemoteStorage, getRetention, type DailyVolume } from '../api';
import { costOf, DAYS_PER_MONTH, PRICES_OF, type Volume } from '../cost';
import { formatBytes, formatCost, message } from '../format';
import { useStatus } from '../status';
import { Dialog } from './Dialog';
import { TAB_LIST, tabClass } from './Tabs';

const REFRESH_MS = 60_000;
/** A new installation would otherwise show one very wide day. */
const MIN_DAYS = 7;
const LABELS = 5;

interface Day {
  date: Date;
  bytes: number;
  cameras: DailyVolume[];
}

const isoDay = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
const shortDate = (d: Date) => d.toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
const longDate = (d: Date) => d.toLocaleDateString(undefined, { weekday: 'long', month: 'long', day: 'numeric' });

/** From the first day with a recording to today, also the empty days between them. */
function daysOf(volumes: DailyVolume[]): Day[] {
  const days: Day[] = [];
  const first = volumes[0]?.day;
  const date = new Date();
  date.setHours(12, 0, 0, 0); // No surprise when the clocks change.
  while (days.length < MIN_DAYS || (first && isoDay(date) >= first)) {
    const cameras = volumes.filter((v) => v.day === isoDay(date));
    days.unshift({ date: new Date(date), bytes: cameras.reduce((sum, v) => sum + v.bytes, 0), cameras });
    date.setDate(date.getDate() - 1);
  }
  return days;
}

/** The top of the axis: 1, 2, 4, 5 or 10 times a power of ten, so that its half is a clean number too. */
function axisTop(max: number) {
  const power = 10 ** Math.floor(Math.log10(Math.max(1, max)));
  return power * [1, 2, 4, 5, 10].find((n) => n * power >= max)!;
}

interface Cost {
  region: string;
  retentionDays: number;
  /** undefined: the prices of this store are not known. */
  of?: (v: Volume) => number;
}

async function getCost(): Promise<Cost> {
  const [store, { remoteDays }] = await Promise.all([getRemoteStorage(), getRetention()]);
  return { region: store.region, retentionDays: remoteDays, of: costOf(store, remoteDays) };
}

/** The average of the complete days. */
function CostEstimate({ volumes, days, cost }: { volumes: DailyVolume[]; days: Day[]; cost: Cost }) {
  if (!cost.of) return <p className="hint">There is no cost estimate: CamSquirrel knows only the prices of AWS.</p>;
  // Today is not over, and the first day is often not complete: the uploads started, or its first recordings are deleted.
  const complete = days.filter((d) => isoDay(d.date) > volumes[0].day).slice(0, -1);
  if (!complete.length) return <p className="hint">The estimated cost needs one complete day of recordings.</p>;
  const { of } = cost;
  const daily = complete.reduce((sum, d) => sum + d.cameras.reduce((s, v) => s + of(v), 0), 0) / complete.length;
  return (
    <>
      <dl className="grid grid-cols-2 gap-3">
        {([['per day', daily], ['per month', daily * DAYS_PER_MONTH]] as const).map(([label, usd]) => (
          <div key={label} className="flex flex-col-reverse rounded-lg border border-line bg-raised px-3 py-2">
            <dt className="text-xs text-muted">{label}</dt><dd className="text-lg font-semibold tabular-nums">{formatCost(usd)}</dd>
          </div>
        ))}
      </dl>
      <p className="hint">
        The average of {complete.length === 1 ? 'one complete day' : `${complete.length} complete days`}: the uploads, and their storage for {cost.retentionDays === 1 ? 'one day' : `${cost.retentionDays} days`}.
        The bill is lower until the store is that old. Prices of S3 Standard in {cost.region}, {PRICES_OF}, without taxes and downloads.
      </p>
    </>
  );
}

/** The days with recordings, the newest first: the total of all cameras, or one camera. */
function VolumeTable({ files, days, cameras, dayCost, onClose }: { files: string; days: Day[]; cameras: { id: string; name: string }[]; dayCost?: (v: Volume) => number; onClose: () => void }) {
  const [camera, setCamera] = useState<string>();
  const rows = days.toReversed().flatMap((d) => {
    const volumes = d.cameras.filter((v) => camera === undefined || v.cameraId === camera);
    if (!volumes.length) return [];
    return [{ date: d.date, recordings: volumes.reduce((sum, v) => sum + v.recordings, 0), bytes: volumes.reduce((sum, v) => sum + v.bytes, 0) }];
  });
  return (
    <Dialog title="Daily volume" onClose={onClose}>
      <nav aria-label="Cameras" className={TAB_LIST}>
        {[{ id: undefined, name: 'All cameras' }, ...cameras].map((c) => (
          <button key={c.id ?? ''} type="button" aria-current={c.id === camera} onClick={() => setCamera(c.id)} className={tabClass(c.id === camera)}>{c.name}</button>
        ))}
      </nav>
      {/* A fixed height: the window does not jump when the tab changes. */}
      <div key={camera ?? ''} tabIndex={0} role="region" aria-label="Volume of each day" className="mt-3 h-96 max-h-[50vh] overflow-y-auto text-sm">
        {rows.length ? (
          <table className="w-full">
            <thead className="sticky top-0 bg-panel text-left text-xs text-muted"><tr><th className="py-1 font-medium">Day</th><th className="py-1 text-right font-medium">{files}</th><th className={`py-1 text-right font-medium ${dayCost ? '' : 'pr-3'}`}>Size</th>{dayCost && <th className="py-1 pr-3 text-right font-medium">Estimated cost</th>}</tr></thead>
            <tbody>
              {rows.map((r) => (
                <tr key={isoDay(r.date)} className="border-t border-line">
                  <td className="py-1.5">{shortDate(r.date)}</td>
                  <td className="py-1.5 text-right tabular-nums">{r.recordings.toLocaleString()}</td><td className={`py-1.5 text-right tabular-nums ${dayCost ? '' : 'pr-3'}`}>{formatBytes(r.bytes)}</td>
                  {dayCost && <td className="py-1.5 pr-3 text-right tabular-nums">{formatCost(dayCost(r))}</td>}
                </tr>
              ))}
            </tbody>
          </table>
        ) : <p className="text-muted">This camera has no recordings here.</p>}
      </div>
    </Dialog>
  );
}

/** One bar for each day. */
export function DailyVolumes({ store }: { store: 'LOCAL' | 'REMOTE' }) {
  const { cameras } = useStatus();
  const [volumes, setVolumes] = useState<DailyVolume[]>();
  const [cost, setCost] = useState<Cost>();
  const [error, setError] = useState<string>();
  const [active, setActive] = useState<number>();
  const [table, setTable] = useState(false);
  useEffect(() => {
    let current = true;
    const load = () => Promise.all([getDailyVolumes(store), store === 'REMOTE' ? getCost() : undefined])
      .then(([v, c]) => { if (current) { setVolumes(v); setCost(c); setError(undefined); } }, (e) => current && setError(message(e)));
    load();
    const timer = setInterval(load, REFRESH_MS);
    return () => { current = false; clearInterval(timer); };
  }, [store]);
  if (!volumes) return error ? <p role="alert" className="text-sm text-red-300">{error}</p> : null;
  if (!volumes.length) return <p className="text-sm text-muted">{store === 'LOCAL' ? 'There are no recordings yet.' : 'Nothing is on S3 yet.'}</p>;

  const days = daysOf(volumes);
  const last = days.length - 1;
  const top = axisTop(Math.max(...days.map((d) => d.bytes)));
  const step = Math.ceil(days.length / LABELS);
  const name = (id: string) => cameras?.find((c) => c.id === id)?.name ?? id;
  // Also a camera that has recordings but is not in the status.
  const tableCameras = [...new Set([...(cameras ?? []).map((c) => c.id), ...volumes.map((v) => v.cameraId)])].map((id) => ({ id, name: name(id) }));
  const shown = active === undefined ? undefined : days[active];
  return (
    <>
      <div className="relative ml-14 h-48" onPointerLeave={() => setActive(undefined)}>
        {[1, 0.5, 0].map((part) => (
          <div key={part} aria-hidden className="absolute inset-x-0 h-px bg-line" style={{ bottom: `${part * 100}%` }}>
            <span className="absolute right-full mr-2 -translate-y-1/2 text-xs whitespace-nowrap text-muted tabular-nums">{part ? formatBytes(top * part) : 0}</span>
          </div>
        ))}
        <div className="absolute inset-0 flex">
          {days.map((d, i) => (
            // The whole column reacts, not only the bar.
            <div key={isoDay(d.date)} onPointerEnter={() => setActive(i)} onPointerDown={() => setActive(i)}
              className={`flex min-w-0 grow basis-0 items-end justify-center px-px ${i === active ? 'bg-white/5' : ''}`}>
              {d.bytes > 0 && <div className="min-h-0.5 w-full max-w-6 rounded-t bg-accent" style={{ height: `${(d.bytes / top) * 100}%` }} />}
            </div>
          ))}
        </div>
        {shown && active !== undefined && (
          <div role="status" className="pointer-events-none absolute bottom-full z-10 mb-1 w-max max-w-64 rounded-lg border border-line bg-raised px-3 py-2 text-xs shadow-lg"
            style={active < days.length / 2 ? { left: `${(active / days.length) * 100}%` } : { right: `${((last - active) / days.length) * 100}%` }}>
            <p className="text-muted">{longDate(shown.date)}{active === last && ', so far'}</p>
            <p className="mt-0.5 text-sm font-semibold">{formatBytes(shown.bytes)}</p>
            {shown.cameras.map((c) => <p key={c.cameraId} className="mt-0.5"><span className="font-medium tabular-nums">{formatBytes(c.bytes)}</span> <span className="text-muted">{name(c.cameraId)}</span></p>)}
          </div>
        )}
      </div>
      <div aria-hidden className="mt-2 ml-14 flex text-xs text-muted">
        {days.map((d, i) => (
          <span key={isoDay(d.date)} className="flex min-w-0 grow basis-0 justify-center whitespace-nowrap">
            {(last - i) % step === 0 && <span>{i === last ? 'Today' : shortDate(d.date)}</span>}
          </span>
        ))}
      </div>
      {cost && (
        <div className="mt-6">
          <h3 className="mb-3 text-sm font-semibold">Estimated cost</h3>
          <CostEstimate volumes={volumes} days={days} cost={cost} />
        </div>
      )}
      <button type="button" className="btn mt-4" onClick={() => setTable(true)}>Show as a table</button>
      {table && <VolumeTable files={store === 'REMOTE' ? 'Recordings and photos' : 'Recordings'} days={days} cameras={tableCameras} dayCost={cost?.of} onClose={() => setTable(false)} />}
    </>
  );
}

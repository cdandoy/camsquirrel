import { GripVertical, Plus, Trash2 } from 'lucide-react';
import { useState, type CSSProperties, type KeyboardEvent, type PointerEvent as ReactPointerEvent } from 'react';
import { Link } from 'react-router';
import { orderCameras, removeCamera, switchCamera, type Camera } from '../api';
import { CameraForm } from '../components/CameraForm';
import { CameraStateBadge } from '../components/CameraStateBadge';
import { Dialog } from '../components/Dialog';
import { Switch } from '../components/Switch';
import { formatRate, message } from '../format';
import { useStatus } from '../status';

function RemoveDialog({ camera, onClose, onRemoved }: { camera: Camera; onClose: () => void; onRemoved: () => void }) {
  const { system } = useStatus();
  const [error, setError] = useState<string>();
  return (
    <Dialog title={`Remove ${camera.name}?`} onClose={onClose}>
      <p className="text-sm">CamSquirrel stops recording this camera and deletes all its recordings, on the local disk and on S3. This
        cannot be undone. To keep the recordings, turn the camera off instead.</p>
      {system?.remote?.lock && <p className="mt-3 text-sm text-amber-300">The locked recordings on S3 stay there until the end of their retention. CamSquirrel deletes them then.</p>}
      {error && <p role="alert" className="mt-3 text-sm text-red-300">{error}</p>}
      <footer className="mt-5 flex justify-end gap-2">
        <button type="button" className="btn" onClick={onClose}>Cancel</button>
        <button type="button" className="btn btn-danger"
          onClick={() => removeCamera(camera.id).then(onRemoved, (e) => setError(message(e)))}>Remove and delete recordings</button>
      </footer>
    </Dialog>
  );
}

const sensitivities = { OFF: 'Off', LOW: 'Low', MEDIUM: 'Medium', HIGH: 'High' };

function Motion({ camera: c }: { camera: Camera }) {
  if (c.sensitivity === 'OFF') return <span className="text-muted">Off</span>;
  return (
    <>
      {sensitivities[c.sensitivity]}{c.record && c.recordMode === 'MOTION' && ', keeps only motion'}
      {c.state === 'ONLINE' && !c.motionWatching && <span className="block text-xs text-amber-300">No pictures yet</span>}
    </>
  );
}

type SwitchName = 'enabled' | 'record' | 'recordSound';
const switchLabels: Record<SwitchName, string> = { enabled: 'Connect', record: 'Record', recordSound: 'Record the sound of' };

function CameraSwitch({ camera, name, reason, onError }: { camera: Camera; name: SwitchName; reason?: string; onError: (message?: string) => void }) {
  const { refresh } = useStatus();
  const [busy, setBusy] = useState(false);
  async function change(on: boolean) {
    setBusy(true);
    try {
      await switchCamera(camera.id, { [name]: on });
      onError();
      await refresh();
    } catch (e) {
      onError(message(e));
    }
    setBusy(false);
  }
  return <Switch on={camera[name]} label={`${switchLabels[name]} ${camera.name}`} disabled={busy}
    reason={camera.readOnly ? 'From the configuration file' : reason} onChange={change} />;
}

interface Drag {
  from: number;
  /** The place where the row lands. */
  to: number;
  /** How far the row follows the pointer. */
  dy: number;
  height: number;
}

const moved = (ids: string[], from: number, to: number) => {
  const result = [...ids];
  result.splice(to, 0, ...result.splice(from, 1));
  return result;
};

/** The order of the rows, which the user changes with the handles. */
function useOrder(onError: (message?: string) => void) {
  const { cameras, refresh } = useStatus();
  const [drag, setDrag] = useState<Drag>();
  /** The new order, until the server has it. */
  const [order, setOrder] = useState<string[]>();
  const place = (c: Camera) => { const i = order?.indexOf(c.id) ?? 0; return i < 0 ? Infinity : i; };
  const rows = order && cameras ? [...cameras].sort((a, b) => (place(a) === place(b) ? 0 : place(a) - place(b))) : cameras ?? [];
  // The simulated cameras are not in the database, and always the last ones.
  const ids = rows.filter((c) => !c.readOnly).map((c) => c.id);

  async function move(from: number, to: number) {
    if (order || to === from || to < 0 || to >= ids.length) return;
    const next = moved(ids, from, to);
    setOrder(next);
    try {
      await orderCameras(next);
      onError();
      await refresh();
    } catch (e) {
      onError(message(e));
    }
    setOrder(undefined);
  }

  function start(e: ReactPointerEvent<HTMLElement>, from: number) {
    if (e.button !== 0 || order || drag) return;
    const row = e.currentTarget.closest('tr')!;
    const boxes = [...row.parentElement!.children].slice(0, ids.length).map((r) => r.getBoundingClientRect());
    const own = boxes[from];
    const { pointerId, clientY } = e;
    let to = from;
    setDrag({ from, to, dy: 0, height: own.height });
    const follow = (p: PointerEvent) => {
      if (p.pointerId !== pointerId) return;
      const dy = Math.min(boxes[boxes.length - 1].bottom - own.bottom, Math.max(boxes[0].top - own.top, p.clientY - clientY));
      // The row passes another one when its edge crosses the middle of that one.
      to = boxes.filter((b, i) => (i < from ? own.top + dy >= b.top + b.height / 2 : i > from && own.bottom + dy > b.top + b.height / 2)).length;
      setDrag({ from, to, dy, height: own.height });
    };
    const end = (save: boolean) => {
      window.removeEventListener('pointermove', follow);
      window.removeEventListener('pointerup', drop);
      window.removeEventListener('pointercancel', cancel);
      window.removeEventListener('keydown', escape);
      setDrag(undefined);
      if (save) move(from, to);
    };
    const drop = (p: PointerEvent) => { if (p.pointerId === pointerId) end(true); };
    const cancel = (p: PointerEvent) => { if (p.pointerId === pointerId) end(false); };
    const escape = (k: globalThis.KeyboardEvent) => { if (k.key === 'Escape') end(false); };
    window.addEventListener('pointermove', follow);
    window.addEventListener('pointerup', drop);
    window.addEventListener('pointercancel', cancel);
    window.addEventListener('keydown', escape);
  }

  function key(e: KeyboardEvent, from: number) {
    const step = { ArrowUp: -1, ArrowDown: 1 }[e.key];
    if (!step || drag) return;
    e.preventDefault();
    move(from, from + step);
  }

  /** The other rows make room for the dragged one. */
  function style(i: number): CSSProperties | undefined {
    if (!drag) return undefined;
    if (i === drag.from) return { transform: `translateY(${drag.dy}px)`, position: 'relative', zIndex: 1 };
    const shift = i > drag.from && i <= drag.to ? -drag.height : i < drag.from && i >= drag.to ? drag.height : 0;
    return { transform: `translateY(${shift}px)`, transition: 'transform 150ms' };
  }

  return { rows, canMove: ids.length > 1, dragged: drag?.from, start, key, style };
}

export function CamerasPage() {
  const [error, setError] = useState<string>();
  const { cameras, refresh } = useStatus();
  const order = useOrder(setError);
  const [adding, setAdding] = useState(false);
  const [removing, setRemoving] = useState<Camera>();
  const done = () => { setAdding(false); setRemoving(undefined); refresh(); };

  return (
    <>
      <div className="mb-4 flex items-center justify-between">
        <h1 className="text-xl font-semibold">Cameras</h1>
        <button type="button" className="btn btn-primary" onClick={() => setAdding(true)}><Plus className="size-4" />Add a camera</button>
      </div>
      {error && <p role="alert" className="mb-3 text-sm text-red-300">{error}</p>}
      <div className="panel overflow-x-auto">
        <table className="w-full text-left text-sm">
          <thead className="text-xs text-muted">
            <tr className="border-b border-line [&>th]:px-4 [&>th]:py-3 [&>th]:font-medium">
              <th>Name</th><th className="text-center">On</th><th className="text-center">Recording</th><th className="text-center">Sound recording</th><th>State</th><th>Address</th><th>Video</th><th>Sound</th><th>Bit rate</th><th>Motion detection</th><th><span className="sr-only">Actions</span></th>
            </tr>
          </thead>
          <tbody>
            {order.rows.map((c, i) => (
              <tr key={c.id} style={order.style(i)}
                className={`border-b border-line last:border-0 [&>td]:px-4 [&>td]:py-3 ${order.dragged === i ? 'bg-slate-800 shadow-lg' : ''}`}>
                <td><div className="flex items-center gap-2">
                  {order.canMove && !c.readOnly && (
                    <button type="button" aria-label={`Move ${c.name}`} title="Drag to change the order, or use the arrow keys"
                      onPointerDown={(e) => order.start(e, i)} onKeyDown={(e) => order.key(e, i)}
                      className="block cursor-grab touch-none rounded py-1 text-muted hover:text-accent active:cursor-grabbing"><GripVertical className="size-4" /></button>
                  )}
                  {c.readOnly ? <span className="font-medium">{c.name}</span>
                    : <Link to={`/cameras/${c.id}`} className="font-medium text-accent hover:underline">{c.name}</Link>}
                </div></td>
                <td><CameraSwitch camera={c} name="enabled" onError={setError} /></td>
                <td><CameraSwitch camera={c} name="record" reason={c.enabled ? undefined : 'The camera is off'} onError={setError} /></td>
                <td><CameraSwitch camera={c} name="recordSound" reason={!c.enabled ? 'The camera is off' : c.record ? undefined : 'The recording is off'} onError={setError} /></td>
                <td><CameraStateBadge state={c.state} /></td>
                <td className="text-muted">{c.host}{c.port !== 554 && `:${c.port}`}{c.path}</td>
                <td className="whitespace-nowrap">{c.stream ? `${c.stream.videoCodec} ${c.stream.width}×${c.stream.height}` : '–'}</td>
                <td>{c.stream?.audioCodec ?? '–'}</td>
                <td className="whitespace-nowrap tabular-nums">{c.stream?.kbps ? formatRate(c.stream.kbps) : '–'}</td>
                <td><Motion camera={c} /></td>
                <td className="text-right whitespace-nowrap">
                  {c.readOnly ? <span className="text-xs text-muted">From the configuration file</span> : (
                    <button type="button" aria-label={`Remove ${c.name}`} title="Remove" onClick={() => setRemoving(c)}
                      className="rounded p-2 text-muted hover:text-red-300"><Trash2 className="size-4" /></button>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        {cameras?.length === 0 && <p className="p-10 text-center text-sm text-muted">No camera yet.</p>}
      </div>
      {adding && (
        <Dialog title="Add a camera" onClose={() => setAdding(false)}><CameraForm onClose={() => setAdding(false)} onSaved={done} /></Dialog>
      )}
      {removing && <RemoveDialog camera={removing} onClose={() => setRemoving(undefined)} onRemoved={done} />}
    </>
  );
}

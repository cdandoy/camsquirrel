import { Plus, Trash2 } from 'lucide-react';
import { useEffect, useEffectEvent, useRef, useState, type KeyboardEvent as ReactKeyboardEvent, type PointerEvent as ReactPointerEvent } from 'react';
import { useBlocker } from 'react-router';
import { getZones, setZones as saveZones, type Camera, type Point, type Zone } from '../api';
import { message } from '../format';
import { Dialog } from './Dialog';
import { LiveVideo } from './LiveVideo';

/** The width of the drawing. Its height follows from the picture. */
const WIDTH = 1000;
/** A click this close to the first corner closes the zone. In pixels of the screen. */
const CLOSE_PX = 14;

const clamp = (n: number) => Math.round(Math.min(1, Math.max(0, n)) * 10_000) / 10_000;
const moved = (points: Point[], dx: number, dy: number) => {
  // The whole zone stops at the border, and keeps its form.
  const xs = points.map((p) => p.x), ys = points.map((p) => p.y);
  const x = Math.min(1 - Math.max(...xs), Math.max(-Math.min(...xs), dx)), y = Math.min(1 - Math.max(...ys), Math.max(-Math.min(...ys), dy));
  return points.map((p) => ({ x: clamp(p.x + x), y: clamp(p.y + y) }));
};

/** Draws the polygons where motion counts over the live picture. */
export function ZoneEditor({ camera }: { camera: Camera }) {
  /** As on the server. undefined: not known yet. */
  const [saved, setSaved] = useState<Zone[]>();
  const [zones, setZones] = useState<Zone[]>([]);
  const [selected, setSelected] = useState<number>();
  /** The corners of a new zone, while the user sets them. */
  const [drawing, setDrawing] = useState<Point[]>();
  const [pointer, setPointer] = useState<Point>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const [done, setDone] = useState(false);
  const svg = useRef<SVGSVGElement>(null);

  useEffect(() => {
    getZones(camera.id).then((z) => { setSaved(z); setZones(z); }, (e) => setError(message(e)));
  }, [camera.id]);

  const dirty = !!drawing?.length || !!saved && JSON.stringify(saved) !== JSON.stringify(zones);
  const blocker = useBlocker(dirty);
  useEffect(() => {
    if (!dirty) return;
    const warn = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [dirty]);

  const { stream } = camera;
  const ratio = stream?.width && stream.height ? stream.width / stream.height : 16 / 9;
  const height = WIDTH / ratio;

  function at(e: { clientX: number; clientY: number }): Point {
    const box = svg.current!.getBoundingClientRect();
    return { x: clamp((e.clientX - box.left) / box.width), y: clamp((e.clientY - box.top) / box.height) };
  }
  const change = (i: number, points: Point[]) => { setDone(false); setZones((z) => z.map((zone, n) => (n === i ? { points } : zone))); };

  function start() {
    setDrawing([]);
    setPointer(undefined);
    setSelected(undefined);
    setDone(false);
  }
  function finish() {
    if (!drawing || drawing.length < 3) return;
    setZones([...zones, { points: drawing }]);
    setSelected(zones.length);
    setDrawing(undefined);
  }
  function remove(i: number) {
    setZones(zones.filter((_, n) => n !== i));
    setSelected(undefined);
    setDone(false);
  }

  function isAtStart(e: { clientX: number; clientY: number }) {
    const box = svg.current!.getBoundingClientRect();
    return !!drawing && drawing.length >= 3 && Math.hypot(e.clientX - box.left - drawing[0].x * box.width, e.clientY - box.top - drawing[0].y * box.height) <= CLOSE_PX;
  }
  function click(e: ReactPointerEvent) {
    if (e.button !== 0) return;
    if (!drawing) return setSelected(undefined);
    if (isAtStart(e)) return finish();
    const p = at(e), last = drawing.at(-1);
    // The second click of a double click.
    if (!last || last.x !== p.x || last.y !== p.y) setDrawing([...drawing, p]);
  }

  /** Follows the pointer until its button is released. */
  function drag(e: ReactPointerEvent, i: number, move: (from: Point, to: Point) => Point[]) {
    if (e.button !== 0 || drawing) return;
    e.stopPropagation();
    setSelected(i);
    const from = at(e), { pointerId } = e;
    const follow = (p: PointerEvent) => { if (p.pointerId === pointerId) change(i, move(from, at(p))); };
    const end = (p: PointerEvent) => {
      if (p.pointerId !== pointerId) return;
      window.removeEventListener('pointermove', follow);
      window.removeEventListener('pointerup', end);
      window.removeEventListener('pointercancel', end);
    };
    window.addEventListener('pointermove', follow);
    window.addEventListener('pointerup', end);
    window.addEventListener('pointercancel', end);
  }

  function removeCorner(i: number, corner: number) {
    const { points } = zones[i];
    if (points.length > 3) change(i, points.filter((_, n) => n !== corner));
  }
  function cornerKey(e: ReactKeyboardEvent, i: number, corner: number) {
    const step = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[e.key];
    if (step) {
      const { points } = zones[i];
      change(i, points.map((p, n) => (n === corner ? { x: clamp(p.x + step[0] / 100), y: clamp(p.y + step[1] / 100) } : p)));
    } else if (e.key === 'Delete' || e.key === 'Backspace') {
      removeCorner(i, corner);
    } else return;
    e.preventDefault();
    e.stopPropagation();
  }

  const onKey = useEffectEvent((e: KeyboardEvent) => {
    if (blocker.state === 'blocked' || document.querySelector('dialog[open]')) return;
    if (drawing) {
      if (e.key === 'Escape') setDrawing(undefined);
      else if (e.key === 'Enter' && drawing.length >= 3) finish();
      else if (e.key === 'Backspace') setDrawing(drawing.slice(0, -1));
      else return;
    } else if (e.key === 'Delete' && selected !== undefined) remove(selected);
    else return;
    e.preventDefault();
  });
  useEffect(() => {
    const listener = (e: KeyboardEvent) => onKey(e);
    window.addEventListener('keydown', listener);
    return () => window.removeEventListener('keydown', listener);
  }, []);

  async function save() {
    setBusy(true);
    setError(undefined);
    try {
      await saveZones(camera.id, zones);
      setSaved(zones);
      setDone(true);
    } catch (e) {
      setError(message(e));
    }
    setBusy(false);
  }

  const path = (points: Point[]) => points.map((p) => `${p.x * WIDTH},${p.y * height}`).join(' ');
  const corners = selected === undefined || drawing ? undefined : zones[selected]?.points;
  const hint = drawing
    ? drawing.length < 3 ? 'Click in the picture to set the corners. Escape cancels.' : 'Click the first corner, or press Enter, to close the zone.'
    : corners ? 'Drag a corner or the zone. Drag a small dot to add a corner, double-click a corner to remove it.'
      : zones.length ? 'Only motion inside the zones counts. Click a zone to change it.' : 'Without a zone, motion counts in the whole picture.';

  return (
    <section className="space-y-3 text-sm">
      {camera.sensitivity === 'OFF' && <p className="text-amber-300">The motion detection of this camera is off, so its zones have no effect.</p>}
      <div className="flex flex-wrap items-center gap-2">
        <p className="mr-auto min-w-60 flex-1 text-muted">{hint}</p>
        {drawing ? <button type="button" className="btn" onClick={() => setDrawing(undefined)}>Cancel the zone</button> : (
          <>
            {corners && <button type="button" className="btn" onClick={() => remove(selected!)}><Trash2 className="size-4" />Remove the zone</button>}
            <button type="button" className="btn" disabled={!saved} onClick={start}><Plus className="size-4" />Add a zone</button>
          </>
        )}
      </div>
      <div className="relative w-full overflow-hidden rounded-xl bg-black select-none" style={{ aspectRatio: ratio, maxWidth: `calc((100dvh - 23rem) * ${ratio})`, minWidth: 'min(100%, 20rem)' }}>
        {camera.state === 'ONLINE' ? <LiveVideo camera={camera.id} sound={false} />
          : <p className="absolute inset-0 grid place-items-center text-muted">There is no picture now.</p>}
        <svg ref={svg} viewBox={`0 0 ${WIDTH} ${height}`} role="group" aria-label="Motion zones"
          className={`absolute inset-0 size-full touch-none ${drawing ? 'cursor-crosshair' : ''}`}
          onPointerDown={click} onPointerMove={drawing && ((e) => setPointer(at(e)))}>
          {zones.length > 0 && (
            <>
              <mask id="outside">
                <rect width={WIDTH} height={height} fill="white" />
                {zones.map((z, i) => <polygon key={i} points={path(z.points)} fill="black" />)}
              </mask>
              <rect width={WIDTH} height={height} fill="black" fillOpacity={0.55} mask="url(#outside)" pointerEvents="none" />
            </>
          )}
          {zones.map((z, i) => (
            <polygon key={i} points={path(z.points)} vectorEffect="non-scaling-stroke" strokeWidth={i === selected ? 3 : 2}
              className={`fill-accent/10 stroke-accent ${drawing ? 'pointer-events-none' : 'cursor-move'}`}
              onPointerDown={(e) => drag(e, i, (from, to) => moved(z.points, to.x - from.x, to.y - from.y))} />
          ))}
          {corners?.map((p, n) => {
            const next = corners[(n + 1) % corners.length], middle = { x: (p.x + next.x) / 2, y: (p.y + next.y) / 2 };
            return (
              <circle key={`middle-${n}`} cx={middle.x * WIDTH} cy={middle.y * height} r={6} className="cursor-copy fill-accent/70 stroke-transparent" strokeWidth={14}
                onPointerDown={(e) => drag(e, selected!, (_, to) => corners.toSpliced(n + 1, 0, to))} />
            );
          })}
          {corners?.map((p, n) => (
            <circle key={n} cx={p.x * WIDTH} cy={p.y * height} r={10} tabIndex={0} role="button" aria-label={`Corner ${n + 1}: arrow keys move it, Delete removes it`}
              className="cursor-grab fill-page stroke-accent" strokeWidth={3} vectorEffect="non-scaling-stroke"
              onDoubleClick={() => removeCorner(selected!, n)} onKeyDown={(e) => cornerKey(e, selected!, n)}
              onPointerDown={(e) => drag(e, selected!, (_, to) => corners.with(n, to))} />
          ))}
          {drawing && drawing.length > 0 && (
            <g pointerEvents="none">
              <polyline points={path(pointer ? [...drawing, pointer] : drawing)} vectorEffect="non-scaling-stroke" strokeWidth={2} className="fill-accent/10 stroke-accent" />
              {drawing.map((p, n) => <circle key={n} cx={p.x * WIDTH} cy={p.y * height} r={n === 0 && drawing.length >= 3 ? 12 : 7} className="fill-page stroke-accent" strokeWidth={3} />)}
            </g>
          )}
        </svg>
        {camera.moving && <span className="pointer-events-none absolute top-3 right-3 rounded-md bg-rose-500 px-2 py-0.5 text-xs font-medium text-white">Motion</span>}
      </div>
      <p className="hint">Motion outside the zones makes no event. With “Only recordings with motion”, it is not kept either.</p>
      {error && <p role="alert" className="text-red-300">{error}</p>}
      <div className="flex items-center gap-3">
        <button type="button" className="btn btn-primary" disabled={busy || !dirty || !!drawing} onClick={save}>Save</button>
        <button type="button" className="btn" disabled={busy || !dirty} onClick={() => { setZones(saved!); setDrawing(undefined); setSelected(undefined); }}>Discard the changes</button>
        {done && !dirty && <p role="status" className="text-emerald-300">Saved. The new zones apply now.</p>}
      </div>
      {blocker.state === 'blocked' && (
        <Dialog title="Leave without saving?" onClose={() => blocker.reset()}>
          <p className="text-sm">The changes of the zones are not saved.</p>
          <footer className="mt-5 flex justify-end gap-2">
            <button type="button" className="btn" onClick={() => blocker.reset()}>Stay</button>
            <button type="button" className="btn btn-danger" onClick={() => blocker.proceed()}>Leave</button>
          </footer>
        </Dialog>
      )}
    </section>
  );
}

import { ChevronLeft, ChevronRight, Pause, Play, RotateCcw, RotateCw, Volume2, VolumeX, X } from 'lucide-react';
import { useEffect, useEffectEvent, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react';
import { getEvents, type Camera, type MotionEvent } from '../api';
import { PlaybackClock } from '../playbackClock';
import { loadRecorded, playableAt, type Known } from '../recorded';
import { CameraStateBadge } from './CameraStateBadge';

const HOUR = 3_600_000;
const SPANS = [1, 6, 24];
const STEP_MS = 10_000;
/** With the Shift key. */
const SMALL_STEP_MS = 1000;
const REFRESH_MS = 10_000;
/** Without a movement of the pointer, a touch or a key. */
const HIDE_MS = 3000;
/** Around the time of the playback, to find the holes. */
const AROUND_MS = 30 * 60_000;
const NEAR_REFRESH_MS = 5000;

/** A click this close to the start of a motion means the start: before it, and after it. A finger is less exact. */
const SNAP_PX = { mouse: 8, touch: 16 };
const SNAP_AFTER_PX = 3;
/** As in style.css. */
const HANDLE_PX = 16;
/** A press that moves further is a drag, which goes to the exact time. */
const DRAG_PX = 3;

const clockTime = (t: number) => new Date(t).toLocaleTimeString();
/** With the date, if it is not today. */
const dayTime = (t: number) => new Date(t).toDateString() === new Date().toDateString() ? clockTime(t)
  : new Date(t).toLocaleString(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });

/** False some seconds after the last action of the user. */
function useActive() {
  const [active, setActive] = useState(true);
  useEffect(() => {
    let timer = setTimeout(() => setActive(false), HIDE_MS);
    let last = '';
    const act = (e: Event) => {
      if (e instanceof PointerEvent && e.type === 'pointermove') {
        // The browser also sends it when the page changes under a pointer that stands still.
        const place = `${e.screenX} ${e.screenY}`;
        if (place === last) return;
        last = place;
      }
      setActive(true);
      clearTimeout(timer);
      timer = setTimeout(() => setActive(false), HIDE_MS);
    };
    const types = ['pointermove', 'pointerdown', 'keydown'];
    types.forEach((t) => window.addEventListener(t, act));
    return () => {
      clearTimeout(timer);
      types.forEach((t) => window.removeEventListener(t, act));
    };
  }, []);
  return active;
}

/**
 * The controls over one camera on the full screen, with a time bar to go back. Without a clock, the camera is live.
 * Keys: left, right (with Shift: 1 s), space.
 */
export function CameraBar({ camera, clock, latest, sound, onSound, onPlay, onLive, onClose }: {
  camera: Camera; clock?: PlaybackClock; latest: () => number; sound: boolean; onSound: (on: boolean) => void;
  /** Plays the recording of this time. */
  onPlay: (time: number) => void; onLive: () => void; onClose: () => void;
}) {
  const [now, setNow] = useState(Date.now);
  const [time, setTime] = useState(() => clock?.time());
  const [paused, setPaused] = useState(clock?.paused ?? false);
  const [hours, setHours] = useState(1);
  const span = hours * HOUR;
  /** The right end. undefined: now. */
  const [end, setEnd] = useState(() => { const t = clock?.time(); return t !== undefined && t < Date.now() - span ? t + span / 2 : undefined; });
  const to = end ?? now, from = to - span;
  const [known, setKnown] = useState<Known>();
  const [events, setEvents] = useState<MotionEvent[]>([]);
  /** The time under the pointer, and of the handle during a drag. */
  const [pointed, setPointed] = useState<{ time: number; motion: boolean }>();
  const [drag, setDrag] = useState<number>();
  const active = useActive();
  const shown = active || (!!clock && paused) || drag !== undefined;

  useEffect(() => {
    setPaused(clock?.paused ?? false);
    const tick = () => { setNow(Date.now()); setTime(clock?.time()); };
    tick();
    const timer = setInterval(tick, clock ? 100 : 1000);
    return () => clearInterval(timer);
  }, [clock]);

  useEffect(() => {
    let current = true;
    const load = () => {
      const e = end ?? Date.now(), s = e - span;
      loadRecorded(camera.id, s, e).then((k) => current && setKnown(k), () => {});
      getEvents(s, e, camera.id).then((v) => current && setEvents(v), () => {});
    };
    load();
    const timer = setInterval(load, REFRESH_MS);
    return () => { current = false; clearInterval(timer); };
  }, [camera.id, span, end]);

  // The bar follows the playback out of its period, but not if the user looks at another period.
  const inside = time !== undefined && time >= from && time <= to;
  const wasInside = useRef(inside);
  useEffect(() => {
    if (time !== undefined && !inside && wasInside.current) show(time + span / 2);
    wasInside.current = inside;
  }, [inside, time]);

  /** Shows the period with this end. */
  function show(e: number) {
    setEnd(e >= Date.now() ? undefined : e);
  }
  function look(e: number) {
    wasInside.current = false;
    show(e);
  }
  /** undefined: the answer for this period is not there yet. */
  const current = known && Math.abs(known.to - to) < 2 * REFRESH_MS && Math.abs(known.to - known.from - span) < 1 ? known : undefined;
  const earlier = () => {
    const e = to - span;
    // Not through empty periods.
    look(current?.previous != null && current.previous < e - span ? current.previous + span / 10 : e);
  };
  const later = () => {
    const e = to + span;
    look(!current ? e : current.next == null ? Date.now() : current.next > e ? current.next + span * 0.9 : e);
  };
  function choose(h: number) {
    const s = h * HOUR;
    setHours(h);
    if (time !== undefined && inside) show(time + s / 2);
    else if (end !== undefined) look(end);
  }

  /** The last step went back: out of a hole, it goes further back. */
  const back = useRef(false);
  /** Kept by the clock, and not by the period of the bar: the user can look at another one. */
  const near = useRef<Known>(undefined);
  function play(t: number, goBack = false) {
    if (t >= latest()) return goLive();
    const covers = [near.current, known].find((k) => k && t >= k.from && t < k.to);
    const target = covers ? playableAt(covers, t, goBack) : t;
    if (target === null || target >= latest()) return goLive();
    back.current = goBack && !covers;
    wasInside.current = target >= from && target <= to;
    if (!wasInside.current) show(target + span / 2);
    onPlay(target);
    setTime(target);
  }
  function goLive() {
    back.current = false;
    setEnd(undefined);
    if (clock) onLive();
  }
  const step = (ms: number) => {
    if (clock) play(clock.time() + ms, ms < 0);
    else if (ms < 0) play(latest() + ms, true);
  };
  const pause = () => {
    if (!clock) return;
    clock.setPaused(!paused);
    setPaused(!paused);
  };

  const skipHole = useEffectEvent(() => {
    if (!clock || drag !== undefined) return;
    const t = clock.time(), k = near.current;
    if (!k || t < k.from || t >= k.to) return;
    const target = playableAt(k, t, back.current);
    if (target === t) back.current = false;
    else if (target === null || target >= latest()) goLive();
    else {
      back.current &&= target < t;
      clock.moveTo(target);
    }
  });
  useEffect(() => {
    if (!clock) return;
    let current = true, loading = false;
    const look = () => {
      const t = clock.time(), k = near.current;
      if (!loading && (!k || t < k.from + STEP_MS || t > k.to - STEP_MS || (k.to > k.at && Date.now() - k.at > NEAR_REFRESH_MS))) {
        loading = true;
        loadRecorded(camera.id, t - AROUND_MS, t + AROUND_MS).then((n) => { if (current) near.current = n; }, () => {}).finally(() => { loading = false; });
      }
      skipHole();
    };
    look();
    const timer = setInterval(look, 250);
    return () => { current = false; clearInterval(timer); near.current = undefined; };
  }, [clock, camera.id]);

  const onKey = useEffectEvent((e: KeyboardEvent) => {
    if (e.ctrlKey || e.altKey || e.metaKey) return; // Alt+Left is the Back of the browser.
    const ms = e.shiftKey ? SMALL_STEP_MS : STEP_MS;
    if (e.key === 'ArrowLeft') step(-ms);
    else if (e.key === 'ArrowRight') step(ms);
    else if (e.key === ' ' && clock) { if (!e.repeat) pause(); }
    else return;
    e.preventDefault(); // Otherwise the focused slider or button also reacts.
  });
  useEffect(() => {
    const listener = (e: KeyboardEvent) => onKey(e);
    window.addEventListener('keydown', listener);
    return () => window.removeEventListener('keydown', listener);
  }, []);

  /** The picture follows the handle. The clock stands still during the drag, and the playback goes on at its end. */
  const dragged = useRef<number>(undefined);
  /** The start of the motion that the user pressed on, until the press becomes a drag. */
  const pressed = useRef<number>(undefined);
  const held = useRef<PlaybackClock>(undefined);
  const dragging = drag !== undefined;
  useEffect(() => {
    if (!dragging || !clock) return;
    clock.setPaused(true);
    held.current = clock;
  }, [dragging, clock]);
  const endDrag = useRef<() => void>(undefined);
  useEffect(() => () => endDrag.current?.(), []); // Escape during a drag.
  const startDrag = (e: ReactPointerEvent<HTMLInputElement>) => {
    if (e.button) return;
    dragged.current = undefined;
    const under = timeAt(e);
    pressed.current = under.motion ? under.time : undefined;
    const x = e.clientX;
    const moved = (m: PointerEvent) => { if (Math.abs(m.clientX - x) > DRAG_PX) pressed.current = undefined; };
    setDrag(time ?? to);
    const end = () => {
      window.removeEventListener('pointermove', moved, true);
      window.removeEventListener('pointerup', up);
      window.removeEventListener('pointercancel', end);
      endDrag.current = undefined;
      held.current?.setPaused(paused);
      held.current = undefined;
      setDrag(undefined);
      setPointed(undefined);
    };
    const up = () => {
      end();
      // Without a change, the press was on the handle.
      const t = pressed.current ?? dragged.current;
      if (t !== undefined) release(t);
    };
    endDrag.current = end;
    window.addEventListener('pointermove', moved, true); // Before the slider changes.
    window.addEventListener('pointerup', up);
    window.addEventListener('pointercancel', end);
  };
  const dragTo = (value: number) => {
    const t = pressed.current ?? value;
    dragged.current = t;
    setDrag(t);
    back.current = false;
    // The newest seconds cannot be played yet. The release there goes live.
    if (clock || t < latest()) onPlay(Math.min(t, latest()));
  };
  const release = useEffectEvent((t: number) => play(t));
  /** The time under the pointer, or the start of a motion next to it. */
  const timeAt = (e: ReactPointerEvent<HTMLElement>) => {
    const r = e.currentTarget.getBoundingClientRect();
    // The slider is wider than the bar: its handle is centered on the ends.
    const inset = e.currentTarget instanceof HTMLInputElement ? HANDLE_PX / 2 : 0;
    const width = r.width - 2 * inset, pixel = span / width;
    const t = from + Math.min(1, Math.max(0, (e.clientX - r.left - inset) / width)) * span;
    const before = SNAP_PX[e.pointerType === 'touch' ? 'touch' : 'mouse'] * pixel;
    const starts = events.map((v) => v.startedAt).filter((v) => v >= from && v - t <= before && t - v <= SNAP_AFTER_PX * pixel);
    return starts.length ? { time: starts.reduce((a, b) => (Math.abs(b - t) < Math.abs(a - t) ? b : a)), motion: true } : { time: t, motion: false };
  };
  const point = (e: ReactPointerEvent<HTMLElement>) => setPointed(timeAt(e));

  const percent = (t: number) => Math.min(100, Math.max(0, ((t - from) / span) * 100));
  const part = (s: number, e: number) => ({ left: `${percent(s)}%`, width: `${percent(e) - percent(s)}%` });
  const value = drag ?? time ?? to;
  const label = drag ?? pointed?.time;
  const button = 'btn bg-black/50 disabled:opacity-40';
  return (
    <div data-shown={shown} className={`absolute inset-0 z-10 flex flex-col justify-between text-sm transition-opacity duration-200 motion-reduce:transition-none ${shown ? '' : 'pointer-events-none opacity-0'}`}>
      <header className="flex items-center gap-3 bg-linear-to-b from-black/80 p-3 pb-10">
        <h2 className="min-w-0 truncate text-base font-semibold drop-shadow">{camera.name}</h2>
        {clock ? <span className="rounded-md bg-amber-500/20 px-2 py-0.5 text-xs font-medium text-amber-300">Recording</span> : <CameraStateBadge state={camera.state} />}
        <button type="button" onClick={onClose} aria-label="Back to all cameras" title="Back to all cameras (Escape)" className={`${button} ml-auto`}><X className="size-5" /></button>
      </header>
      <div role="group" aria-label="Playback" className="bg-linear-to-t from-black/90 via-black/70 p-3 pt-12">
        <div className="flex flex-wrap items-center gap-2">
          <button type="button" className={button} aria-label="Back 10 seconds" title="Back 10 s (left arrow), 1 s with Shift" onClick={() => step(-STEP_MS)}><RotateCcw className="size-4" /></button>
          <button type="button" className={button} disabled={!clock} aria-label={paused ? 'Play' : 'Pause'} title={paused ? 'Play (space)' : 'Pause (space)'} onClick={pause}>
            {paused ? <Play className="size-4" /> : <Pause className="size-4" />}
          </button>
          <button type="button" className={button} disabled={!clock} aria-label="Forward 10 seconds" title="Forward 10 s (right arrow), 1 s with Shift" onClick={() => step(STEP_MS)}><RotateCw className="size-4" /></button>
          {(clock || camera.stream?.audioCodec) && (
            <button type="button" className={`${button} ${sound ? 'text-accent' : ''}`} aria-pressed={sound} aria-label={`Sound of ${camera.name}`} title={sound ? 'Turn the sound off' : 'Turn the sound on'} onClick={() => onSound(!sound)}>
              {sound ? <Volume2 className="size-4" /> : <VolumeX className="size-4" />}
            </button>
          )}
          <span className="px-2 tabular-nums">{time === undefined ? 'Live' : new Date(time).toLocaleString()}</span>
          {clock && <button type="button" className="btn btn-primary" onClick={goLive}>Back to live</button>}
          <div className="ml-auto flex items-center gap-2">
            <button type="button" className={button} disabled={!!current && current.previous == null} aria-label="Earlier" title="Earlier" onClick={earlier}><ChevronLeft className="size-4" /></button>
            <div role="group" aria-label="Period of the time bar" className="flex gap-1 rounded-lg border border-line bg-black/50 p-1">
              {SPANS.map((h) => (
                <button key={h} type="button" aria-pressed={h === hours} onClick={() => choose(h)}
                  className={`rounded-md px-2 py-1 whitespace-nowrap ${h === hours ? 'bg-accent font-medium text-teal-950' : 'text-muted hover:text-slate-100'}`}>{h} h</button>
              ))}
            </div>
            <button type="button" className={button} disabled={end === undefined} aria-label="Later" title="Later" onClick={later}><ChevronRight className="size-4" /></button>
          </div>
        </div>
        <div className="mt-3 px-2">
          <div className="relative h-8 touch-none" onPointerMove={point} onPointerLeave={() => setPointed(undefined)}>
            {label !== undefined && (
              <span className="pointer-events-none absolute bottom-full mb-1 -translate-x-1/2 rounded bg-black px-2 py-1 text-xs whitespace-nowrap tabular-nums"
                style={{ left: `clamp(4rem, ${percent(label)}%, 100% - 4rem)` }}>{pointed?.motion && (drag === undefined || drag === pointed.time) ? 'Motion ' : ''}{dayTime(label)}</span>
            )}
            {/* Striped: there is no recording. */}
            <div className="absolute inset-x-0 top-2.5 h-3 overflow-hidden rounded bg-slate-800 bg-[repeating-linear-gradient(135deg,transparent_0_4px,rgb(255_255_255/0.08)_4px_8px)]">
              {known?.periods.map((p) => <span key={p.from} data-recorded className="absolute inset-y-0 bg-slate-500" style={part(p.from, p.to)} />)}
              {events.map((e) => <span key={e.id} data-motion className="absolute inset-y-0 min-w-0.5 bg-rose-500" style={part(e.startedAt, e.endedAt)} />)}
            </div>
            <input type="range" aria-label="Time" aria-valuetext={time === undefined ? 'Live' : dayTime(value)} min={from} max={to} step="any" value={value}
              onPointerDown={startDrag} onChange={(e) => { const t = e.target.valueAsNumber; if (drag === undefined) play(t); else dragTo(t); }}
              className="time-slider absolute inset-0" />
          </div>
          <p className="flex justify-between text-xs text-slate-300 tabular-nums"><span>{dayTime(from)}</span><span>{end === undefined ? 'Now' : dayTime(to)}</span></p>
        </div>
      </div>
    </div>
  );
}

import { ChevronLeft, ChevronRight, Download, Pause, Play, RotateCcw, RotateCw, Volume2, VolumeX, X } from 'lucide-react';
import { useEffect, useEffectEvent, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react';
import { getEvents, MAX_VIDEO_MS, videoUrl, type Camera, type MotionEvent } from '../api';
import { PlaybackClock } from '../playbackClock';
import { loadRecorded, playableAt, type Known } from '../recorded';
import { CameraStateBadge } from './CameraStateBadge';

const MINUTE = 60_000;
/** In minutes. */
const SPANS = [60, 6 * 60, 24 * 60];
/** To choose a range for the download. */
const RANGE_SPANS = [5, 15, 60];
/** The range at the start: before and after the time of the playback. */
const RANGE_MARGIN_MS = 10_000;
const MIN_RANGE_MS = 1000;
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

const length = (ms: number) => { const s = Math.round(ms / 1000); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; };

/** Where a range must start to be in the recording nearest to `t`: the same, if it is in one. In a short recording, it starts with it. */
function nearestStart(known: Known, t: number, size: number) {
  const starts = known.periods.map((p) => {
    const first = Math.max(p.from, known.from);
    return Math.max(first, Math.min(t, p.to - size));
  });
  return starts.length ? starts.reduce((a, b) => (Math.abs(b - t) < Math.abs(a - t) ? b : a)) : t;
}

type Edge = 'from' | 'to';
interface Range { from: number; to: number }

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
 * Keys: left, right (with Shift: 1 s), space, D to choose a range for the download. There, left and right move an end of the range.
 */
export function CameraBar({ camera, clock, latest, sound, onSound, onPlay, onLive, onClose, onEscape }: {
  camera: Camera; clock?: PlaybackClock; latest: () => number; sound: boolean; onSound: (on: boolean) => void;
  /** Plays the recording of this time. */
  onPlay: (time: number) => void; onLive: () => void; onClose: () => void;
  /** What Escape does in place of the end of the full screen. */
  onEscape: (action: (() => void) | undefined) => void;
}) {
  const [now, setNow] = useState(Date.now);
  const [time, setTime] = useState(() => clock?.time());
  const [paused, setPaused] = useState(clock?.paused ?? false);
  const [minutes, setMinutes] = useState(SPANS[0]);
  const span = minutes * MINUTE;
  /** The right end. undefined: now. */
  const [end, setEnd] = useState(() => { const t = clock?.time(); return t !== undefined && t < Date.now() - span ? t + span / 2 : undefined; });
  const to = end ?? now, from = to - span;
  const [known, setKnown] = useState<Known>();
  const [events, setEvents] = useState<MotionEvent[]>([]);
  /** The time under the pointer, and of the handle during a drag. */
  const [pointed, setPointed] = useState<{ time: number; motion: boolean }>();
  const [drag, setDrag] = useState<number>();
  /** Set while the user chooses what to download. */
  const [range, setRange] = useState<Range>();
  const selecting = !!range;
  /** The end that the arrow keys move: the last one that the user touched. */
  const [edge, setEdge] = useState<Edge>('from');
  const [grabbed, setGrabbed] = useState(false);
  const active = useActive();
  const shown = active || (!!clock && paused) || drag !== undefined || selecting;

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
  /** The last search for a recording, until the user does something else with the range. */
  const search = useRef<object>(undefined);
  /** To an earlier or later period. The range for the download goes with the bar, to the recording nearest to its place on it. */
  function turn(e: number) {
    look(e);
    if (!range) return;
    const last = Math.min(e, Date.now()), size = range.to - range.from, t = Math.min(range.from + last - to, latest() - size);
    const mine = search.current = {};
    pauseAt(true);
    setRange({ from: t, to: t + size });
    loadRecorded(camera.id, last - span, last).then((k) => nearestStart(k, t, size), () => t).then((start) => {
      if (search.current !== mine) return;
      placeRange(start, size);
      if (start + size > last) look(start + size); // Both ends stay on the bar.
    });
  }
  /** undefined: the answer for this period is not there yet. */
  const current = known && Math.abs(known.to - to) < 2 * REFRESH_MS && Math.abs(known.to - known.from - span) < 1 ? known : undefined;
  const earlier = () => {
    const e = to - span;
    // Not through empty periods.
    turn(current?.previous != null && current.previous < e - span ? current.previous + span / 10 : e);
  };
  const later = () => {
    const e = to + span;
    turn(!current ? e : current.next == null ? Date.now() : current.next > e ? current.next + span * 0.9 : e);
  };
  function choose(m: number) {
    const s = m * MINUTE;
    setMinutes(m);
    if (range) look((range.from + range.to + s) / 2);
    else if (time !== undefined && inside) show(time + s / 2);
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
  const pauseAt = (p: boolean) => {
    clock?.setPaused(p);
    setPaused(p);
  };
  const pause = () => {
    if (!clock) return;
    // Plays only the range, again from its start after its end.
    const t = clock.time();
    if (range && paused && (t < range.from || t >= range.to)) { onPlay(range.from); setTime(range.from); }
    pauseAt(!paused);
  };

  /** What the user saw before the choice of a range, to go back to it. `time`: undefined for live. */
  const before = useRef<{ time?: number; minutes: number; end?: number }>(undefined);
  /** The playback stands still during the choice. */
  const stopped = useRef<{ clock: PlaybackClock; paused: boolean }>(undefined);
  useEffect(() => {
    if (!selecting || !clock) return; // From live, the clock comes a moment later.
    stopped.current ??= { clock, paused: clock.paused };
    clock.setPaused(true);
    setPaused(true);
  }, [selecting, clock]);
  const resume = () => {
    const s = stopped.current;
    stopped.current = undefined;
    s?.clock.setPaused(s.paused);
    if (s) setPaused(s.paused);
  };
  useEffect(() => () => { search.current = undefined; resume(); }, []); // Escape during the choice.
  function startRange() {
    if (drag !== undefined) return;
    const t = clock?.time(), last = latest();
    const e = Math.min((t ?? last) + RANGE_MARGIN_MS, last), s = e - 2 * RANGE_MARGIN_MS;
    before.current = { time: t, minutes, end };
    back.current = false;
    setRange({ from: s, to: e });
    setEdge('from');
    setPointed(undefined);
    setMinutes(RANGE_SPANS[0]);
    // Not undefined: the bar must not move under the pointer.
    setEnd(Math.min((s + e + RANGE_SPANS[0] * MINUTE) / 2, Date.now()));
    if (!clock) onPlay(e);
  }
  function endRange() {
    const b = before.current;
    if (!b) return;
    before.current = undefined;
    search.current = undefined;
    setRange(undefined);
    setGrabbed(false);
    setMinutes(b.minutes);
    wasInside.current = false; // The bar shows the same period as before, also without the playback in it.
    setEnd(b.end);
    resume();
    if (b.time === undefined) return onLive();
    onPlay(b.time);
    setTime(b.time);
  }
  const cancelRange = useEffectEvent(() => endRange());
  useEffect(() => {
    if (!selecting) return;
    onEscape(() => cancelRange());
    return () => onEscape(undefined);
  }, [selecting, onEscape]);
  /** The picture follows the end of the range. */
  function moveEdge(which: Edge, t: number) {
    if (!range) return;
    const moved = which === 'from' ? Math.min(Math.max(t, range.to - MAX_VIDEO_MS), range.to - MIN_RANGE_MS)
      : Math.max(Math.min(t, range.from + MAX_VIDEO_MS, latest()), range.from + MIN_RANGE_MS);
    search.current = undefined;
    setRange({ ...range, [which]: moved });
    setEdge(which);
    showEdge(moved);
  }
  /** Moves the whole range. The picture follows its start. */
  function moveRange(t: number) {
    if (!range) return;
    const size = range.to - range.from;
    // Both ends stay on the bar, if they were there before.
    placeRange(Math.min(Math.max(t, Math.min(from, range.from)), Math.max(to - size, range.from)), size);
  }
  function placeRange(t: number, size: number) {
    const s = Math.min(t, latest() - size);
    search.current = undefined;
    setRange({ from: s, to: s + size });
    setEdge('from');
    showEdge(s);
  }
  function showEdge(t: number) {
    if (!paused) pauseAt(true);
    onPlay(t);
    setTime(t);
  }
  // The playback of the range stops at its end.
  const ended = !!range && !paused && time !== undefined && time >= range.to;
  const stopAtEnd = useEffectEvent(() => {
    pauseAt(true);
    if (range) { onPlay(range.to); setTime(range.to); }
  });
  useEffect(() => { if (ended) stopAtEnd(); }, [ended]);
  const track = useRef<HTMLDivElement>(null);
  /** From the pointer to the end of the range that it holds, or to the start if it holds the whole range, in ms. */
  const grip = useRef(0);
  const trackTime = (e: ReactPointerEvent) => {
    const r = track.current!.getBoundingClientRect();
    return from + ((e.clientX - r.left) / r.width) * span;
  };
  const grab = (which: Edge) => (e: ReactPointerEvent<HTMLElement>) => {
    if (e.button || !range) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    grip.current = range[which] - trackTime(e);
    setGrabbed(true);
    moveEdge(which, range[which]);
  };
  const grabRange = (e: ReactPointerEvent<HTMLElement>) => {
    if (e.button || !range) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    grip.current = range.from - trackTime(e);
  };
  const pullRange = (e: ReactPointerEvent<HTMLElement>) => {
    if (!range || !e.currentTarget.hasPointerCapture(e.pointerId)) return;
    const t = Math.min(to, Math.max(from, trackTime(e))) + grip.current;
    if (!grabbed && Math.abs(t - range.from) < 1) return; // A press alone changes nothing.
    setGrabbed(true);
    moveRange(t);
  };
  const pull = (which: Edge) => (e: ReactPointerEvent<HTMLElement>) => {
    if (e.currentTarget.hasPointerCapture(e.pointerId)) moveEdge(which, Math.min(to, Math.max(from, trackTime(e) + grip.current)));
  };

  const skipHole = useEffectEvent(() => {
    // A paused range shows exactly its ends, also in a hole.
    if (!clock || drag !== undefined || (range && paused)) return;
    const t = clock.time(), k = near.current;
    if (!k || t < k.from || t >= k.to) return;
    const target = playableAt(k, t, back.current);
    if (target === t) back.current = false;
    else if (range && (target === null || target >= range.to)) stopAtEnd();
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
    if (e.key.toLowerCase() === 'd') { if (!e.repeat) { if (range) endRange(); else startRange(); } }
    else if (range && (e.key === 'ArrowLeft' || e.key === 'ArrowRight')) moveEdge(edge, range[edge] + (e.key === 'ArrowLeft' ? -SMALL_STEP_MS : SMALL_STEP_MS));
    else if (e.key === 'ArrowLeft') step(-ms);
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
  const label = range ? (grabbed ? range[edge] : undefined) : drag ?? pointed?.time;
  const empty = !!range && !!known && known.from <= range.from && known.to >= range.to && !known.periods.some((p) => p.from < range.to && p.to > range.from);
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
          {!range && <button type="button" className={button} aria-label="Back 10 seconds" title="Back 10 s (left arrow), 1 s with Shift" onClick={() => step(-STEP_MS)}><RotateCcw className="size-4" /></button>}
          <button type="button" className={button} disabled={!clock} aria-label={paused ? 'Play' : 'Pause'} title={paused ? 'Play (space)' : 'Pause (space)'} onClick={pause}>
            {paused ? <Play className="size-4" /> : <Pause className="size-4" />}
          </button>
          {!range && <button type="button" className={button} disabled={!clock} aria-label="Forward 10 seconds" title="Forward 10 s (right arrow), 1 s with Shift" onClick={() => step(STEP_MS)}><RotateCw className="size-4" /></button>}
          {(clock || camera.stream?.audioCodec) && (
            <button type="button" className={`${button} ${sound ? 'text-accent' : ''}`} aria-pressed={sound} aria-label={`Sound of ${camera.name}`} title={sound ? 'Turn the sound off' : 'Turn the sound on'} onClick={() => onSound(!sound)}>
              {sound ? <Volume2 className="size-4" /> : <VolumeX className="size-4" />}
            </button>
          )}
          {range ? <>
            <span className="px-2 tabular-nums">{new Date(range.from).toLocaleString()} – {clockTime(range.to)}</span>
            {empty ? <span className="text-muted">No recording in this range</span>
              // The range ends after the browser has followed the link.
              : <a href={videoUrl(camera.id, range.from, range.to)} download className="btn btn-primary" onClick={() => setTimeout(endRange)}><Download className="size-4" />Download range ({length(range.to - range.from)})</a>}
            <button type="button" className={button} title="Cancel (Escape or D)" onClick={endRange}>Cancel</button>
          </> : <>
            <span className="px-2 tabular-nums">{time === undefined ? 'Live' : new Date(time).toLocaleString()}</span>
            {clock && <button type="button" className="btn btn-primary" onClick={goLive}>Back to live</button>}
            <button type="button" className={button} title="Download a part of the recording (D)" onClick={startRange}><Download className="size-4" />Download</button>
          </>}
          <div className="ml-auto flex items-center gap-2">
            <button type="button" className={button} disabled={!!current && current.previous == null} aria-label="Earlier" title="Earlier" onClick={earlier}><ChevronLeft className="size-4" /></button>
            <div role="group" aria-label="Period of the time bar" className="flex gap-1 rounded-lg border border-line bg-black/50 p-1">
              {(range ? RANGE_SPANS : SPANS).map((m) => (
                <button key={m} type="button" aria-pressed={m === minutes} onClick={() => choose(m)}
                  className={`rounded-md px-2 py-1 whitespace-nowrap ${m === minutes ? 'bg-accent font-medium text-teal-950' : 'text-muted hover:text-slate-100'}`}>{m < 60 ? `${m} min` : `${m / 60} h`}</button>
              ))}
            </div>
            <button type="button" className={button} disabled={end === undefined} aria-label="Later" title="Later" onClick={later}><ChevronRight className="size-4" /></button>
          </div>
        </div>
        <div className="mt-3 px-2">
          <div ref={track} className="relative h-8 touch-none" onPointerMove={point} onPointerLeave={() => setPointed(undefined)}>
            {label !== undefined && (
              <span className="pointer-events-none absolute bottom-full mb-1 -translate-x-1/2 rounded bg-black px-2 py-1 text-xs whitespace-nowrap tabular-nums"
                style={{ left: `clamp(4rem, ${percent(label)}%, 100% - 4rem)` }}>{!range && pointed?.motion && (drag === undefined || drag === pointed.time) ? 'Motion ' : ''}{range ? clockTime(label) : dayTime(label)}</span>
            )}
            {/* Striped: there is no recording. */}
            <div className="absolute inset-x-0 top-2.5 h-3 overflow-hidden rounded bg-slate-800 bg-[repeating-linear-gradient(135deg,transparent_0_4px,rgb(255_255_255/0.08)_4px_8px)]">
              {known?.periods.map((p) => <span key={p.from} data-recorded className="absolute inset-y-0 bg-slate-500" style={part(p.from, p.to)} />)}
              {events.map((e) => <span key={e.id} data-motion className="absolute inset-y-0 min-w-0.5 bg-rose-500" style={part(e.startedAt, e.endedAt)} />)}
            </div>
            {range ? <>
              <span className="pointer-events-none absolute top-2.5 left-0 h-3 rounded-l bg-black/60" style={{ width: `${percent(range.from)}%` }} />
              <span className="pointer-events-none absolute top-2.5 right-0 h-3 rounded-r bg-black/60" style={{ width: `${100 - percent(range.to)}%` }} />
              <span data-range title="Drag to move the range" onPointerDown={grabRange} onPointerMove={pullRange} onLostPointerCapture={() => setGrabbed(false)}
                className="absolute inset-y-0 cursor-grab touch-none active:cursor-grabbing" style={part(range.from, range.to)} />
              {time !== undefined && time >= from && time <= to && <span className="pointer-events-none absolute top-1.5 h-5 w-0.5 -translate-x-1/2 bg-white" style={{ left: `${percent(time)}%` }} />}
              {(['from', 'to'] as const).map((which) => range[which] >= from && range[which] <= to && (
                // The place to press is mostly outside of the range: the two ends stay apart in a short one.
                <span key={which} role="slider" tabIndex={0} aria-label={which === 'from' ? 'Start of the range' : 'End of the range'}
                  aria-valuemin={from} aria-valuemax={to} aria-valuenow={range[which]} aria-valuetext={clockTime(range[which])}
                  onFocus={() => setEdge(which)} onPointerDown={grab(which)} onPointerMove={pull(which)} onLostPointerCapture={() => setGrabbed(false)}
                  className={`absolute inset-y-0 w-8 cursor-ew-resize touch-none ${which === 'from' ? '-translate-x-6' : '-translate-x-2'}`} style={{ left: `${percent(range[which])}%` }}>
                  <span className={`absolute inset-y-0.5 w-2 border-y-3 ${which === 'from' ? 'left-6 border-l-3' : 'right-6 border-r-3'} ${which === edge ? 'border-amber-300' : 'border-amber-500'}`} />
                </span>
              ))}
            </> : <input type="range" aria-label="Time" aria-valuetext={time === undefined ? 'Live' : dayTime(value)} min={from} max={to} step="any" value={value}
              onPointerDown={startDrag} onChange={(e) => { const t = e.target.valueAsNumber; if (drag === undefined) play(t); else dragTo(t); }}
              className="time-slider absolute inset-0" />}
          </div>
          <p className="flex justify-between text-xs text-slate-300 tabular-nums"><span>{dayTime(from)}</span><span>{end === undefined ? 'Now' : dayTime(to)}</span></p>
        </div>
      </div>
    </div>
  );
}

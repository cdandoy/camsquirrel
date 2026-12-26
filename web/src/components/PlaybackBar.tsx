import { Pause, Play, RotateCcw, RotateCw } from 'lucide-react';
import { useEffect, useEffectEvent, useState } from 'react';
import { getEvents, type MotionEvent } from '../api';
import type { PlaybackClock } from '../playbackClock';

const STEP_MS = 10_000;
/** With the Shift key. */
const SMALL_STEP_MS = 1000;
/** The time that the width of the bar represents, and the part of it before the start. */
const SPAN_MS = 5 * 60_000;
const BEFORE_MS = 30_000;

const clockTime = (t: number) => new Date(t).toLocaleTimeString();

/** The controls of the recordings that all cameras play together, always visible at the bottom. Keys: left, right (with Shift: 1 s), space, Escape. */
export function PlaybackBar({ clock, latest, fullScreen, back, onBack }: { clock: PlaybackClock; latest: () => number; fullScreen: boolean; back: string; onBack: () => void }) {
  const [time, setTime] = useState(() => clock.time());
  const [from, setFrom] = useState(() => clock.time() - BEFORE_MS);
  const [paused, setPaused] = useState(clock.paused);
  const [events, setEvents] = useState<MotionEvent[]>([]);
  const to = from + SPAN_MS;

  useEffect(() => {
    const timer = setInterval(() => setTime(clock.time()), 100);
    return () => clearInterval(timer);
  }, [clock]);

  // One camera alone paused the clock for its live picture, and starts it again when it closes.
  useEffect(() => setPaused(clock.paused), [clock]);

  // The playback, or a jump, left the bar.
  const outside = time < from || time > to;
  useEffect(() => {
    if (outside) setFrom(clock.time() - BEFORE_MS);
  }, [outside, clock]);

  useEffect(() => {
    let current = true;
    const load = () => getEvents(from, to).then((e) => current && setEvents(e), () => {});
    load();
    const timer = setInterval(load, 5000);
    return () => { current = false; clearInterval(timer); };
  }, [from, to]);

  const moveTo = (t: number) => {
    clock.moveTo(Math.min(t, latest()));
    setTime(clock.time());
  };
  const pause = () => {
    clock.setPaused(!paused);
    setPaused(!paused);
  };
  /** The clock stands still during a drag. Otherwise it moves the handle away from the pointer. */
  const startDrag = () => {
    clock.setPaused(true);
    const end = () => {
      window.removeEventListener('pointerup', end);
      window.removeEventListener('pointercancel', end);
      clock.setPaused(paused);
    };
    window.addEventListener('pointerup', end);
    window.addEventListener('pointercancel', end);
  };

  const onKey = useEffectEvent((e: KeyboardEvent) => {
    if (e.ctrlKey || e.altKey || e.metaKey) return; // Alt+Left is the Back of the browser.
    const step = e.shiftKey ? SMALL_STEP_MS : STEP_MS;
    if (e.key === 'ArrowLeft') moveTo(clock.time() - step);
    else if (e.key === 'ArrowRight') moveTo(clock.time() + step);
    else if (e.key === ' ') { if (!e.repeat) pause(); }
    // On the full screen, the first Escape only ends the full screen. Held down, it does not end the playback too.
    else if (e.key === 'Escape') { if (!e.repeat && !fullScreen && !document.fullscreenElement) onBack(); return; }
    else return;
    e.preventDefault(); // Otherwise the focused slider or button also reacts.
  });
  useEffect(() => {
    const listener = (e: KeyboardEvent) => onKey(e);
    window.addEventListener('keydown', listener);
    return () => window.removeEventListener('keydown', listener);
  }, []);

  const percent = (t: number) => Math.min(100, Math.max(0, ((t - from) / SPAN_MS) * 100));
  return (
    <div role="group" aria-label="Playback" className={`order-last border-t border-line bg-panel p-3 text-sm ${fullScreen ? '' : 'sticky -bottom-4 z-10 -mx-4 mt-auto -mb-4 lg:-bottom-6 lg:-mx-6 lg:-mb-6'}`}>
      <div className="flex flex-wrap items-center gap-2">
        <button type="button" className="btn" aria-label="Back 10 seconds" title="Back 10 s (left arrow), 1 s with Shift" onClick={() => moveTo(clock.time() - STEP_MS)}><RotateCcw className="size-4" /></button>
        <button type="button" className="btn" aria-label={paused ? 'Play' : 'Pause'} title={paused ? 'Play (space)' : 'Pause (space)'} onClick={pause}>
          {paused ? <Play className="size-4" /> : <Pause className="size-4" />}
        </button>
        <button type="button" className="btn" aria-label="Forward 10 seconds" title="Forward 10 s (right arrow), 1 s with Shift" onClick={() => moveTo(clock.time() + STEP_MS)}><RotateCw className="size-4" /></button>
        <span className="mr-auto px-2 tabular-nums">{new Date(time).toLocaleString()}</span>
        <button type="button" className="btn btn-primary" title="Escape" onClick={onBack}>{back}</button>
      </div>
      <div className="mt-2 px-2">
        <div className="relative h-6">
          <div className="absolute inset-x-0 top-2 h-2 overflow-hidden rounded bg-slate-700">
            <div className="h-full bg-amber-500/60" style={{ width: `${percent(time)}%` }} />
            {events.map((e) => (
              <span key={e.id} className="absolute inset-y-0 min-w-1 bg-rose-500"
                style={{ left: `${percent(e.startedAt)}%`, width: `${percent(e.endedAt) - percent(e.startedAt)}%` }} />
            ))}
          </div>
          <input type="range" aria-label="Time" aria-valuetext={clockTime(time)} min={from} max={to} step={200} value={time}
            onPointerDown={startDrag} onChange={(e) => moveTo(e.target.valueAsNumber)} className="time-slider absolute inset-0" />
        </div>
        <p className="flex justify-between text-xs text-muted tabular-nums"><span>{clockTime(from)}</span><span>{clockTime(to)}</span></p>
      </div>
    </div>
  );
}

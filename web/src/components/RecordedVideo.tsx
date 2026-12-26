import Hls, { ErrorDetails, type Fragment } from 'hls.js';
import { useEffect, useRef, useState } from 'react';
import { playlistUrl } from '../api';
import type { PlaybackClock } from '../playbackClock';

const MINUTE = 60_000;
/** The server can delete recordings that are one hour old. A playlist that grows must not contain them: see `period`. */
const RECENT_MS = 15 * MINUTE;
const TICK_MS = 200;
/** There is no recording yet. */
const RETRY_MS = 5000;
/** The player failed: start it again. */
const RESTART_MS = 500;
/** Two segments that follow each other can have a small hole between them. */
const HOLE_MS = 1500;
/** A larger difference to the clock is corrected with a jump. While the clock stands still, the picture is more exact. */
const MAX_DRIFT_S = 0.5;
const MAX_DRIFT_PAUSED_S = 0.05;

/** The end of the period to load. In the future, the playlist grows with the recording. */
function period(from: number) {
  const now = Date.now();
  return now - from < RECENT_MS ? from + 30 * MINUTE : Math.min(from + 60 * MINUTE, now);
}

/** The position of a time in the video, or null if there is no recording. */
function positionAt(fragments: Fragment[], time: number) {
  for (const f of fragments) {
    const start = f.programDateTime ?? 0;
    if (time < start - HOLE_MS) return null;
    if (time < start + f.duration * 1000) return f.start + Math.max(0, time - start) / 1000;
  }
  return null;
}

/** Shows the recording of the time of the clock. */
export function RecordedVideo({ camera, clock, sound }: { camera: string; clock: PlaybackClock; sound: boolean }) {
  const video = useRef<HTMLVideoElement>(null);
  const [from, setFrom] = useState(() => clock.time() - MINUTE);
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<'loading' | 'playing' | 'missing'>('loading');

  useEffect(() => {
    const element = video.current!;
    const to = period(from);
    let empty = !Hls.isSupported();
    let retry: ReturnType<typeof setTimeout> | undefined;
    let hls: Hls | undefined;
    if (!empty) {
      // The position is set below, when the playlist is known.
      hls = new Hls({ autoStartLoad: false });
      hls.on(Hls.Events.ERROR, (_, data) => {
        if (!data.fatal) return;
        console.warn('hls', camera, data.details, data.error?.message);
        // The server answers 404 if there is no recording in the whole period.
        empty = data.details === ErrorDetails.MANIFEST_LOAD_ERROR && data.response?.code === 404;
        setState(empty ? 'missing' : 'loading');
        retry ??= setTimeout(() => setAttempt((n) => n + 1), empty ? RETRY_MS : RESTART_MS);
      });
      hls.loadSource(playlistUrl(camera, from, to));
      hls.attachMedia(element);
    }

    let loading = false;
    const follow = () => {
      const time = clock.time();
      if (time < from || time >= to) return setFrom(time - MINUTE);
      const fragments = hls?.levels[0]?.details?.fragments;
      // The playlist itself loads only after startLoad().
      if (hls?.levels.length && !loading) {
        loading = true;
        hls.startLoad(0);
      }
      if (retry && !empty) return;
      if (!fragments && !empty) return;
      const position = empty || !fragments ? null : positionAt(fragments, time);
      if (position === null) {
        element.pause();
        clock.ready(camera);
        return setState('missing');
      }
      const drift = Math.abs(element.currentTime - position);
      if (drift > (clock.running ? MAX_DRIFT_S : MAX_DRIFT_PAUSED_S) && !element.seeking) element.currentTime = position;
      if (element.readyState >= HTMLMediaElement.HAVE_FUTURE_DATA && drift <= MAX_DRIFT_S) {
        clock.ready(camera);
        setState('playing');
      } else {
        // Keeps the last picture during a short wait.
        setState((s) => (s === 'missing' ? 'loading' : s));
      }
      if (clock.running && element.paused) element.play().catch(() => {});
      if (!clock.running && !element.paused) element.pause();
    };
    const timer = setInterval(follow, TICK_MS);
    return () => {
      clearInterval(timer);
      clearTimeout(retry);
      hls?.destroy();
    };
  }, [camera, clock, from, attempt]);

  return (
    <div className="relative h-full">
      <video ref={video} muted={!sound} playsInline className={`h-full w-full bg-black object-contain ${state === 'playing' ? '' : 'invisible'}`} />
      {state !== 'playing' && (
        <p className="absolute inset-0 grid place-items-center text-sm text-muted">{state === 'missing' ? 'Feed not available' : 'Loading…'}</p>
      )}
    </div>
  );
}

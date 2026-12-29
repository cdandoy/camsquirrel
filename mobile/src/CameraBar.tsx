import { useEffect, useRef, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { getEvents, type Camera, type MotionEvent } from './api';
import { IconButton, SoundButton } from './FeedView';
import { latestPlayable, type Playback, type PlaybackState } from './playback';
import { loadRecorded, type Known } from './recorded';
import { colors, shared } from './theme';
import { dayTime, TimeBar } from './TimeBar';

const HOUR = 60 * 60_000;
const SPANS = [HOUR, 6 * HOUR, 24 * HOUR];
const STEP_MS = 10_000;
const REFRESH_MS = 10_000;
const TICK_MS = 250;
/** The bar itself moves less often while it ends now. */
const NOW_MS = 5000;

/** What the camera has in the period of the bar. */
interface Content { camera: string; span: number; known: Known; events: MotionEvent[] }

/** The controls of one camera, with a time bar to go back. As `CameraBar` of the web page. */
export function CameraBar({ server, camera, playback, state, sound, onSound, onDragging }: {
  server: string; camera: Camera; playback: Playback; state: PlaybackState; sound: boolean; onSound: (on: boolean) => void; onDragging: (dragging: boolean) => void;
}) {
  const { active, paused } = state;
  const [now, setNow] = useState(Date.now);
  const [time, setTime] = useState(() => playback.time());
  const [span, setSpan] = useState(HOUR);
  /** The right end. undefined: now. */
  const [end, setEnd] = useState<number>();
  const to = end ?? now, from = to - span;
  const [content, setContent] = useState<Content>();
  const [drag, setDrag] = useState<number>();

  useEffect(() => {
    const tick = () => {
      setNow((n) => (Date.now() - n >= NOW_MS ? Date.now() : n));
      setTime(playback.time());
    };
    tick();
    const timer = setInterval(tick, active ? TICK_MS : NOW_MS);
    return () => clearInterval(timer);
  }, [playback, active]);
  useEffect(() => { if (!active) setEnd(undefined); }, [active]);

  useEffect(() => {
    let current = true;
    const load = () => {
      const e = Math.round(end ?? Date.now()), s = e - span;
      Promise.all([loadRecorded(server, camera.id, s, e), getEvents(server, s, e, camera.id)])
        .then(([known, events]) => current && setContent({ camera: camera.id, span, known, events }), () => {}); // The next one can work.
    };
    load();
    const timer = setInterval(load, REFRESH_MS);
    return () => { current = false; clearInterval(timer); };
  }, [server, camera.id, span, end]);
  const shown = content?.camera === camera.id ? content : undefined;
  /** undefined: the answer for this period is not there yet. */
  const known = shown && shown.span === span && Math.abs(shown.known.to - to) < 2 * REFRESH_MS ? shown.known : undefined;

  // The bar follows the playback out of its period, but not if the user looks at another period.
  const inside = time !== undefined && time >= from && time <= to;
  const wasInside = useRef(inside);
  useEffect(() => {
    if (time !== undefined && !inside && wasInside.current && drag === undefined) show(time + span / 2);
    wasInside.current = inside;
  }, [inside, time]);

  /** Shows the period with this end. */
  function show(e: number) {
    setNow(Date.now());
    setEnd(e >= Date.now() ? undefined : e);
  }
  function look(e: number) {
    wasInside.current = false;
    show(e);
  }
  const earlier = () => {
    const e = to - span;
    // Not through empty periods.
    look(known?.previous != null && known.previous < e - span ? known.previous + span / 10 : e);
  };
  const later = () => {
    const e = to + span;
    look(!known ? e : known.next == null ? Date.now() : known.next > e ? known.next + span * 0.9 : e);
  };
  function choose(s: number) {
    setSpan(s);
    if (time !== undefined && inside) show(time + s / 2);
    else if (end !== undefined) look(end);
  }

  function play(t: number, back = false) {
    if (t >= latestPlayable()) return goLive();
    wasInside.current = t >= from && t <= to;
    if (!wasInside.current) show(t + span / 2);
    playback.play(t, back);
    setTime(playback.time());
  }
  function goLive() {
    setEnd(undefined);
    playback.live();
    setTime(undefined);
  }
  const step = (ms: number) => {
    if (time !== undefined) play((playback.time() ?? time) + ms, ms < 0);
    else if (ms < 0) play(latestPlayable() + ms, true);
  };
  /** The picture follows the finger. */
  function dragTo(t: number) {
    if (drag === undefined) {
      playback.setDragging(true);
      onDragging(true);
    }
    setDrag(t);
    // The newest seconds cannot be played yet. The release there goes live.
    if (active || t < latestPlayable()) playback.preview(t);
  }
  function release(t: number | undefined) {
    playback.setDragging(false);
    onDragging(false);
    setDrag(undefined);
    if (t !== undefined) play(t);
  }

  const value = drag ?? time;
  return (
    <View>
      <View style={styles.row}>
        <View style={styles.time}>
          <Text style={[shared.text, styles.timeText]} numberOfLines={1}>{value === undefined ? 'Live' : dayTime(value, true)}</Text>
          {active && <Pressable accessibilityRole="button" onPress={goLive} hitSlop={6} style={styles.live}><Text style={styles.liveText}>Back to live</Text></Pressable>}
        </View>
        <View style={styles.group}>
          <IconButton icon="rewind-10" label="Back 10 seconds" onPress={() => step(-STEP_MS)} />
          <IconButton icon={paused ? 'play' : 'pause'} label={paused ? 'Play' : 'Pause'} disabled={!active} onPress={() => playback.setPaused(!paused)} />
          <IconButton icon="fast-forward-10" label="Forward 10 seconds" disabled={!active} onPress={() => step(STEP_MS)} />
          {(active || camera.stream?.audioCodec) && <SoundButton camera={camera.name} on={sound} onPress={() => onSound(!sound)} />}
        </View>
        <View style={[styles.group, styles.period]}>
          <IconButton icon="chevron-left" label="Earlier" disabled={!!known && known.previous == null} onPress={earlier} />
          {SPANS.map((s) => (
            <Pressable key={s} accessibilityRole="button" accessibilityState={{ selected: s === span }} accessibilityLabel={`Show ${s / HOUR} hours on the time bar`} onPress={() => choose(s)} hitSlop={{ top: 8, bottom: 8 }}
              style={[styles.span, s === span && styles.spanOn]}>
              <Text style={[styles.spanText, s === span && { color: colors.onAccent }]}>{s / HOUR} h</Text>
            </Pressable>
          ))}
          <IconButton icon="chevron-right" label="Later" disabled={end === undefined} onPress={later} />
        </View>
      </View>
      <TimeBar from={from} to={to} toNow={end === undefined} time={value} periods={shown?.known.periods} events={shown?.events}
        onDrag={dragTo} onRelease={release} onStep={(back) => step(back ? -STEP_MS : STEP_MS)} />
    </View>
  );
}

const styles = StyleSheet.create({
  row: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center' },
  time: { flexGrow: 1, minHeight: 44, flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 8 },
  timeText: { fontVariant: ['tabular-nums'] },
  live: { borderRadius: 8, paddingHorizontal: 12, paddingVertical: 6, backgroundColor: colors.accent },
  liveText: { color: colors.onAccent, fontSize: 14, fontWeight: '600' },
  group: { flexDirection: 'row', alignItems: 'center' },
  period: { marginLeft: 'auto' },
  span: { minWidth: 36, alignItems: 'center', borderRadius: 6, paddingHorizontal: 5, paddingVertical: 6 },
  spanOn: { backgroundColor: colors.accent },
  spanText: { color: colors.text, fontSize: 13 },
});

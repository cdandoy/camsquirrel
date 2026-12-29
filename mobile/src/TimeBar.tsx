import { memo, useRef, useState } from 'react';
import { PanResponder, StyleSheet, Text, View } from 'react-native';
import type { MotionEvent, Recorded } from './api';
import { colors, shared } from './theme';

/** Beside the bar. At the edge of the screen, a drag is the Back gesture of the system. */
const MARGIN = 28;
const HANDLE = 18;
/** A touch this close to the start of a motion means the start: before it, and after it. */
const SNAP_BEFORE = 16;
const SNAP_AFTER = 3;
/** A press that moves further is a drag, which goes to the exact time. */
const DRAG = 4;

/** With the date, if it is not today. */
export const dayTime = (t: number, seconds = false) => new Date(t).toDateString() === new Date().toDateString()
  ? new Date(t).toLocaleTimeString(undefined, seconds ? undefined : { hour: 'numeric', minute: '2-digit' })
  : new Date(t).toLocaleString(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit', second: seconds ? '2-digit' : undefined });

/** A period of a camera: where it has recordings, its motions, and the time of the playback. `time`: undefined for live. */
export function TimeBar({ from, to, toNow, time, periods, events, onDrag, onRelease, onStep }: {
  from: number; to: number; toNow: boolean; time?: number; periods?: Recorded['periods']; events?: MotionEvent[];
  onDrag: (time: number) => void;
  /** undefined: the drag was interrupted. */
  onRelease: (time?: number) => void; onStep: (back: boolean) => void;
}) {
  const [width, setWidth] = useState(0);
  /** The bar does not move during a drag. */
  const held = useRef<{ from: number; to: number; x: number; motion?: number }>(undefined);
  const shown = held.current ?? { from, to };
  const percent = (t: number) => Math.min(100, Math.max(0, ((t - shown.from) / (shown.to - shown.from)) * 100));

  const props = useRef({ from, to, width, events, onDrag, onRelease });
  props.current = { from, to, width, events, onDrag, onRelease };
  const responder = useRef(PanResponder.create({
    onStartShouldSetPanResponder: () => props.current.width > 0,
    onMoveShouldSetPanResponder: () => props.current.width > 0,
    onPanResponderTerminationRequest: () => false,
    onPanResponderGrant: ({ nativeEvent: e }) => {
      const p = props.current, x = e.locationX - MARGIN;
      held.current = { from: p.from, to: p.to, x };
      const t = timeAt(x), pixel = (p.to - p.from) / p.width;
      const starts = (p.events ?? []).map((v) => v.startedAt).filter((v) => v >= p.from && v - t <= SNAP_BEFORE * pixel && t - v <= SNAP_AFTER * pixel);
      held.current.motion = starts.length ? starts.reduce((a, b) => (Math.abs(b - t) < Math.abs(a - t) ? b : a)) : undefined;
      p.onDrag(held.current.motion ?? t);
    },
    onPanResponderMove: (_, { dx }) => {
      const h = held.current;
      if (!h || (Math.abs(dx) <= DRAG && h.motion !== undefined)) return;
      h.motion = undefined;
      props.current.onDrag(timeAt(h.x + dx));
    },
    onPanResponderRelease: (_, { dx }) => {
      const h = held.current;
      if (!h) return;
      const t = h.motion ?? timeAt(h.x + dx);
      held.current = undefined;
      props.current.onRelease(t);
    },
    onPanResponderTerminate: () => {
      held.current = undefined;
      props.current.onRelease();
    },
  })).current;
  function timeAt(x: number) {
    const h = held.current!;
    return h.from + Math.min(1, Math.max(0, x / props.current.width)) * (h.to - h.from);
  }

  const text = time === undefined ? 'Live' : dayTime(time, true);
  return (
    <View>
      <View {...responder.panHandlers} style={styles.touch} accessible accessibilityRole="adjustable" accessibilityLabel="Time" accessibilityValue={{ text }}
        accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]} onAccessibilityAction={(e) => onStep(e.nativeEvent.actionName === 'decrement')}>
        <View style={styles.inert} onLayout={(e) => setWidth(e.nativeEvent.layout.width)}>
          <View style={styles.track}><Marks from={shown.from} to={shown.to} periods={periods} events={events} /></View>
          <View style={[styles.handle, { left: `${percent(time ?? to)}%` }]} />
        </View>
      </View>
      <View style={styles.ends}>
        <Text style={shared.muted}>{dayTime(shown.from)}</Text>
        <Text style={shared.muted}>{toNow ? 'Now' : dayTime(shown.to)}</Text>
      </View>
    </View>
  );
}

/** Not again for each step of the playback: a day can have hundreds of them. */
const Marks = memo(function Marks({ from, to, periods, events }: { from: number; to: number; periods?: Recorded['periods']; events?: MotionEvent[] }) {
  const part = (s: number, e: number) => {
    const left = Math.max(0, (s - from) / (to - from)), right = Math.min(1, (e - from) / (to - from));
    return { left: `${left * 100}%`, width: `${Math.max(0, right - left) * 100}%` } as const;
  };
  const visible = (s: number, e: number) => e > from && s < to;
  return (
    <>
      {periods?.filter((p) => visible(p.from, p.to)).map((p) => <View key={p.from} style={[styles.mark, styles.recorded, part(p.from, p.to)]} />)}
      {events?.filter((e) => visible(e.startedAt, e.endedAt)).map((e) => <View key={e.id} style={[styles.mark, styles.motion, part(e.startedAt, e.endedAt)]} />)}
    </>
  );
});

const styles = StyleSheet.create({
  touch: { height: 44, paddingHorizontal: MARGIN, justifyContent: 'center' },
  // The place of a touch then counts from the outer view.
  inert: { height: 44, justifyContent: 'center', pointerEvents: 'none' },
  track: { height: 12, borderRadius: 4, overflow: 'hidden', backgroundColor: '#1e293b' },
  mark: { position: 'absolute', top: 0, bottom: 0 },
  recorded: { backgroundColor: '#64748b' },
  motion: { minWidth: 2, backgroundColor: '#f43f5e' },
  handle: { position: 'absolute', width: HANDLE, height: HANDLE, marginLeft: -HANDLE / 2, borderRadius: HANDLE / 2, borderWidth: 3, borderColor: '#fff', backgroundColor: colors.accent },
  ends: { flexDirection: 'row', justifyContent: 'space-between', paddingHorizontal: MARGIN, marginTop: -6 },
});

import { useEffect, useRef, type ReactNode } from 'react';
import { Animated, PanResponder, StyleSheet, type GestureResponderEvent } from 'react-native';

const MAX_SCALE = 6;

/**
 * Two fingers zoom the picture, and one finger moves it while it is larger. `ratio`: of the picture, which is in the
 * middle of the view. Without a zoom, a touch with one finger stays with the parent: there it is a swipe.
 */
export function Zoom({ width, height, ratio, onZoomed, children }: {
  width: number; height: number; ratio: number; onZoomed: (zoomed: boolean) => void; children: ReactNode;
}) {
  const scale = useRef(new Animated.Value(1)).current;
  const x = useRef(new Animated.Value(0)).current;
  const y = useRef(new Animated.Value(0)).current;
  const now = useRef({ scale: 1, x: 0, y: 0 });
  /** The state and the fingers from which the present movement counts. */
  const start = useRef({ scale: 1, x: 0, y: 0, fingers: 0, centerX: 0, centerY: 0, distance: 0 });
  const props = useRef({ width, height, ratio, onZoomed });
  props.current = { width, height, ratio, onZoomed };
  useEffect(() => () => props.current.onZoomed(false), []);

  const responder = useRef(PanResponder.create({
    onStartShouldSetPanResponder: () => now.current.scale > 1,
    onStartShouldSetPanResponderCapture: (e) => e.nativeEvent.touches.length > 1,
    onMoveShouldSetPanResponderCapture: (e) => e.nativeEvent.touches.length > 1,
    onPanResponderTerminationRequest: () => false,
    onPanResponderGrant: begin,
    onPanResponderMove: move,
    onPanResponderRelease: end,
    onPanResponderTerminate: end,
  })).current;

  /** The middle of the fingers, from the middle of the view, and the distance between them. */
  function fingers({ nativeEvent: { touches } }: GestureResponderEvent) {
    const [a, b = a] = touches;
    return {
      fingers: Math.min(touches.length, 2),
      centerX: (a.pageX + b.pageX) / 2 - props.current.width / 2,
      centerY: (a.pageY + b.pageY) / 2 - props.current.height / 2,
      distance: Math.hypot(a.pageX - b.pageX, a.pageY - b.pageY),
    };
  }
  function begin(e: GestureResponderEvent) {
    if (e.nativeEvent.touches.length) start.current = { ...now.current, ...fingers(e) };
  }
  function move(e: GestureResponderEvent) {
    if (!e.nativeEvent.touches.length) return;
    const f = fingers(e), s = start.current;
    if (f.fingers !== s.fingers) return begin(e); // One finger more or less: no jump.
    const next = f.fingers > 1 && s.distance > 0 ? Math.min(MAX_SCALE, Math.max(1, (s.scale * f.distance) / s.distance)) : s.scale;
    // The point of the picture between the fingers stays there.
    set(next, f.centerX - ((s.centerX - s.x) * next) / s.scale, f.centerY - ((s.centerY - s.y) * next) / s.scale);
  }
  function end() {
    if (now.current.scale < 1.05) set(1, 0, 0);
    props.current.onZoomed(now.current.scale > 1);
  }
  function set(nextScale: number, nextX: number, nextY: number) {
    const { width: w, height: h, ratio: r } = props.current;
    const maxX = Math.max(0, (Math.min(w, h * r) * nextScale - w) / 2);
    const maxY = Math.max(0, (Math.min(h, w / r) * nextScale - h) / 2);
    now.current = { scale: nextScale, x: Math.min(maxX, Math.max(-maxX, nextX)), y: Math.min(maxY, Math.max(-maxY, nextY)) };
    scale.setValue(now.current.scale);
    x.setValue(now.current.x);
    y.setValue(now.current.y);
  }
  return (
    <Animated.View {...responder.panHandlers} collapsable={false} style={[styles.page, { width, height }]}>
      <Animated.View style={{ width, height, transform: [{ translateX: x }, { translateY: y }, { scale }] }}>{children}</Animated.View>
    </Animated.View>
  );
}

const styles = StyleSheet.create({ page: { overflow: 'hidden' } });

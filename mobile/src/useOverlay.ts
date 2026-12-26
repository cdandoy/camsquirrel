import { useCallback, useEffect, useRef, useState } from 'react';
import { Animated, Easing } from 'react-native';

const ANIMATION_MS = 280;

/** Controls over the pictures: a touch shows them, and they disappear `ms` after it. `atStart`: also shown at first. */
export function useOverlay(ms: number, atStart: boolean) {
  const [shown, setShown] = useState(atStart);
  const opacity = useRef(new Animated.Value(atStart ? 1 : 0)).current;
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);

  const show = useCallback(() => {
    setShown(true);
    clearTimeout(timer.current);
    timer.current = setTimeout(() => setShown(false), ms);
  }, [ms]);
  useEffect(() => {
    if (atStart) show();
    return () => clearTimeout(timer.current);
  }, [atStart, show]);
  useEffect(() => { Animated.timing(opacity, { toValue: shown ? 1 : 0, duration: ANIMATION_MS, easing: Easing.out(Easing.cubic), useNativeDriver: true }).start(); }, [shown, opacity]);

  return {
    /** For the view that contains the pictures. Also at the end of a touch: the time counts from there. */
    touches: { onTouchStart: show, onTouchEnd: show, onTouchCancel: show },
    /** For the Animated.View with the controls. Hidden controls get no touch. */
    controls: {
      pointerEvents: shown ? 'box-none' : 'none', accessibilityElementsHidden: !shown, importantForAccessibility: shown ? 'auto' : 'no-hide-descendants',
    } as const,
    opacity,
    /** The controls come from this vertical distance, and go back there. */
    slide: (from: number) => ({ transform: [{ translateY: opacity.interpolate({ inputRange: [0, 1], outputRange: [from, 0] }) }] }),
  };
}

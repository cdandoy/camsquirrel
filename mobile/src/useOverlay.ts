import { useCallback, useEffect, useRef, useState } from 'react';
import { Animated, Easing } from 'react-native';

const ANIMATION_MS = 280;

/** Controls over the pictures: visible at first and after a touch, for `ms`. `hold`: they stay. */
export function useOverlay(ms: number, hold: boolean) {
  const [recent, setRecent] = useState(true);
  const shown = recent || hold;
  const opacity = useRef(new Animated.Value(1)).current;
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);

  const show = useCallback(() => {
    setRecent(true);
    clearTimeout(timer.current);
    timer.current = setTimeout(() => setRecent(false), ms);
  }, [ms]);
  useEffect(() => {
    show();
    return () => clearTimeout(timer.current);
  }, [show]);
  useEffect(() => { Animated.timing(opacity, { toValue: shown ? 1 : 0, duration: ANIMATION_MS, easing: Easing.out(Easing.cubic), useNativeDriver: true }).start(); }, [shown, opacity]);

  return {
    /** For the view that contains the pictures. Also at the end of a touch: the time counts from there. */
    touches: { onTouchStart: show, onTouchEnd: show, onTouchCancel: show },
    /** For the Animated.View with the controls. Hidden controls get no touch. */
    controls: {
      pointerEvents: shown ? 'auto' : 'none', accessibilityElementsHidden: !shown, importantForAccessibility: shown ? 'auto' : 'no-hide-descendants',
    } as const,
    opacity,
    /** The controls come from this vertical distance, and go back there. */
    slide: (from: number) => ({ transform: [{ translateY: opacity.interpolate({ inputRange: [0, 1], outputRange: [from, 0] }) }] }),
  };
}

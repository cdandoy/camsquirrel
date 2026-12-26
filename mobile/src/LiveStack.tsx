import { useRef, type ComponentRef } from 'react';
import { Animated, ScrollView, StyleSheet, useWindowDimensions, View, type NativeScrollEvent, type NativeSyntheticEvent } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { pictureRatio, type Corner } from './api';
import { FeedView, SoundButton } from './FeedView';
import type { Feeds } from './Live';
import { colors } from './theme';
import { useOverlay } from './useOverlay';

const CONTROLS_MS = 3000;
const SLIDE = 24;

/** Portrait: the feeds, one below the other. A touch shows the names and the sound buttons for some seconds. */
export function LiveStack({ cameras, feeds, selected, onSelect, sound, onSound, namePosition }: Feeds & { namePosition: Corner }) {
  const insets = useSafeAreaInsets();
  const scroll = useRef<ComponentRef<typeof ScrollView>>(null);
  const { width } = useWindowDimensions();
  const overlay = useOverlay(CONTROLS_MS, true);
  const placed = useRef(false);
  const name = { ...(namePosition.startsWith('TOP') ? { top: 0 } : { bottom: 0 }), ...(namePosition.endsWith('LEFT') ? { left: 0 } : { right: 0 }) };

  /** After the full screen: at the same camera. */
  function place() {
    if (placed.current) return;
    placed.current = true;
    const before = cameras.slice(0, Math.max(0, cameras.findIndex((c) => c.id === selected)));
    const top = before.reduce((y, c) => y + width / pictureRatio(c), 0);
    if (top) scroll.current?.scrollTo({ y: top, animated: false });
  }
  function scrolled({ nativeEvent: e }: NativeSyntheticEvent<NativeScrollEvent>) {
    if (sound) return; // The camera with the sound stays the selected one.
    let middle = 0;
    const first = cameras.find((c) => {
      const height = width / pictureRatio(c);
      middle += height;
      return middle - height / 2 > e.contentOffset.y;
    });
    if (first) onSelect(first.id);
  }
  return (
    <ScrollView
      {...overlay.touches} style={styles.page} contentContainerStyle={{ paddingBottom: insets.bottom }}
      ref={scroll} onContentSizeChange={place} onScroll={overlay.touches.onTouchStart} scrollEventThrottle={500} onScrollEndDrag={scrolled} onMomentumScrollEnd={scrolled}
    >
      {cameras.map((c) => (
        <View key={c.id} style={{ width: '100%', aspectRatio: pictureRatio(c) }}>
          <FeedView camera={c} feed={feeds[c.id]}>
            <Animated.View {...overlay.controls} style={[StyleSheet.absoluteFill, { opacity: overlay.opacity }]}>
              <Animated.Text style={[styles.name, name, overlay.slide(namePosition.startsWith('TOP') ? -SLIDE : SLIDE)]} numberOfLines={1}>{c.name}</Animated.Text>
              {c.state === 'ONLINE' && (
                <Animated.View style={[styles.sound, namePosition === 'BOTTOM_RIGHT' ? { left: 0 } : { right: 0 }, overlay.slide(SLIDE)]}>
                  <SoundButton camera={c.name} on={sound === c.id} onPress={() => onSound(sound === c.id ? undefined : c.id)} />
                </Animated.View>
              )}
            </Animated.View>
          </FeedView>
        </View>
      ))}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1 },
  name: { position: 'absolute', maxWidth: '75%', margin: 8, paddingHorizontal: 8, paddingVertical: 3, borderRadius: 6, overflow: 'hidden', backgroundColor: 'rgba(0, 0, 0, 0.55)', color: colors.text, fontSize: 14, fontWeight: '600' },
  sound: { position: 'absolute', bottom: 0 },
});

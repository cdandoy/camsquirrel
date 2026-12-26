import { NavigationBar } from 'expo-navigation-bar';
import { StatusBar } from 'expo-status-bar';
import { useMemo, useState } from 'react';
import { Animated, ScrollView, StyleSheet, Text, View, type NativeScrollEvent, type NativeSyntheticEvent } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { pictureRatio } from './api';
import { FeedView, SoundButton } from './FeedView';
import type { Feeds } from './Live';
import { colors } from './theme';
import { useOverlay } from './useOverlay';
import { Zoom } from './Zoom';

const BAR_MS = 2000;
const BAR_HEIGHT = 52;

/** Landscape: one feed on the full screen. A swipe shows the next or the previous one, a touch shows the bar, and two fingers zoom. */
export function LivePager({ cameras, feeds, selected, onSelect, sound, onSound }: Feeds) {
  /** The real size: the system bars can disappear a moment after the rotation. */
  const [{ width, height }, setSize] = useState({ width: 0, height: 0 });
  const insets = useSafeAreaInsets();
  const overlay = useOverlay(BAR_MS, false);
  const [zoomed, setZoomed] = useState(false);
  const index = Math.max(0, cameras.findIndex((c) => c.id === selected));
  const camera = cameras[index];
  // Another size or list starts again at the selected camera. A new offset during a swipe would stop the swipe.
  const pages = `${width} ${cameras.map((c) => c.id).join(' ')}`;
  const start = useMemo(() => ({ x: index * width, y: 0 }), [pages]);

  function scrolled({ nativeEvent: e }: NativeSyntheticEvent<NativeScrollEvent>) {
    if (Math.abs(e.layoutMeasurement.width - width) > 1) return;
    const next = cameras[Math.round(e.contentOffset.x / width)];
    if (!next || next.id === camera?.id) return;
    onSelect(next.id);
    if (sound) onSound(next.id); // The sound belongs to the visible picture.
  }
  return (
    <View style={styles.page} {...overlay.touches} onLayout={({ nativeEvent: { layout } }) => setSize({ width: layout.width, height: layout.height })}>
      <StatusBar hidden />
      <NavigationBar hidden />
      {width > 0 && <ScrollView
        key={pages}
        scrollEnabled={!zoomed} horizontal pagingEnabled showsHorizontalScrollIndicator={false} contentOffset={start} onScroll={scrolled} scrollEventThrottle={16}
      >
        {cameras.map((c) => (
          <Zoom key={c.id} width={width} height={height} ratio={pictureRatio(c)} onZoomed={setZoomed}><FeedView camera={c} feed={feeds[c.id]} /></Zoom>
        ))}
      </ScrollView>}
      <Animated.View
        {...overlay.controls}
        style={[styles.bar, { opacity: overlay.opacity, paddingLeft: Math.max(insets.left, 16), paddingRight: Math.max(insets.right, 8) }, overlay.slide(-BAR_HEIGHT)]}
      >
        <Text style={styles.name} numberOfLines={1}>{camera?.name}</Text>
        {camera?.state === 'ONLINE' && <SoundButton camera={camera.name} on={sound === camera.id} onPress={() => onSound(sound === camera.id ? undefined : camera.id)} />}
      </Animated.View>
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: '#000' },
  bar: { position: 'absolute', top: 0, left: 0, right: 0, minHeight: BAR_HEIGHT, flexDirection: 'row', alignItems: 'center', backgroundColor: 'rgba(0, 0, 0, 0.6)' },
  name: { flex: 1, color: colors.text, fontSize: 18, fontWeight: '600' },
});

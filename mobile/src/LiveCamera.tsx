import { NavigationBar } from 'expo-navigation-bar';
import { StatusBar } from 'expo-status-bar';
import { useVideoPlayer, VideoView } from 'expo-video';
import { useEffect, useMemo, useState } from 'react';
import { ActivityIndicator, Animated, AppState, BackHandler, ScrollView, StyleSheet, Text, View, type NativeScrollEvent, type NativeSyntheticEvent } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { pictureRatio, type Camera } from './api';
import { CameraBar } from './CameraBar';
import { FeedView, IconButton, Message } from './FeedView';
import type { Feeds } from './Live';
import { LIVE, Playback } from './playback';
import { colors } from './theme';
import { useOverlay } from './useOverlay';
import { Zoom } from './Zoom';

const CONTROLS_MS = 3000;
const SLIDE = 24;

/** One camera on the full screen, live or at a time of its recordings. A swipe shows the next or the previous one, a touch shows the controls, and two fingers zoom. */
export function LiveCamera({ server, cameras, camera, feeds, sound, onSound, onSelect, onRecorded, onClose }: Feeds & {
  server: string; camera: Camera; onSelect: (camera: string) => void; onRecorded: (recorded: boolean) => void; onClose: () => void;
}) {
  /** The real size: the system bars can disappear a moment after the rotation. */
  const [{ width, height }, setSize] = useState({ width: 0, height: 0 });
  const insets = useSafeAreaInsets();
  const [zoomed, setZoomed] = useState(false);
  const [dragging, setDragging] = useState(false);
  const player = useVideoPlayer(null);
  const [state, setState] = useState(LIVE);
  const [playback, setPlayback] = useState<Playback>();
  const overlay = useOverlay(CONTROLS_MS, dragging || state.paused);
  const index = cameras.findIndex((c) => c.id === camera.id);
  // Another size or list starts again at the selected camera. A new offset during a swipe would stop the swipe.
  const pages = `${width} ${cameras.map((c) => c.id).join(' ')}`;
  const start = useMemo(() => ({ x: index * width, y: 0 }), [pages]);

  useEffect(() => {
    const p = new Playback(player, server, camera.id, setState);
    setPlayback(p);
    const listeners = [
      player.addListener('statusChange', ({ status }) => { if (status === 'error') p.playerFailed(); else p.step(); }),
      player.addListener('playToEnd', () => p.playerEnded()),
      AppState.addEventListener('change', (s) => { if (s === 'active') p.goOn(); }),
    ];
    return () => { p.dispose(); listeners.forEach((l) => l.remove()); };
    // Not the camera: the playback goes on with the next one.
  }, [player, server]);
  useEffect(() => playback?.setCamera(camera.id), [playback, camera.id]);
  useEffect(() => { player.muted = sound !== camera.id; }, [player, sound, camera.id]);
  useEffect(() => onRecorded(state.active), [state.active, onRecorded]);
  useEffect(() => {
    const back = BackHandler.addEventListener('hardwareBackPress', () => { onClose(); return true; });
    return () => back.remove();
  }, [onClose]);

  function scrolled({ nativeEvent: e }: NativeSyntheticEvent<NativeScrollEvent>) {
    if (Math.abs(e.layoutMeasurement.width - width) > 1) return;
    const next = cameras[Math.round(e.contentOffset.x / width)];
    if (next && next.id !== camera.id) onSelect(next.id);
  }
  /** The last picture of the previous camera stays until the next one has its recording. */
  const recorded = state.camera ?? camera.id;
  const page = (c: Camera) => !state.active ? <FeedView camera={c} feed={feeds[c.id]} /> : (
    <View style={styles.page}>
      {c.id === recorded && <View style={[StyleSheet.absoluteFill, styles.picture]}>
        {/* A normal view of Android: the other kind cannot be zoomed and moved. */}
        <VideoView player={player} style={styles.page} contentFit="contain" nativeControls={false} allowsPictureInPicture={false} fullscreenOptions={{ enable: false }} surfaceType="textureView" />
      </View>}
      {c.id === camera.id && state.problem ? <Message text={state.problem} />
        : (c.id !== recorded || state.loading) && <ActivityIndicator color={colors.accent} size="large" style={StyleSheet.absoluteFill} />}
    </View>
  );
  const sides = { paddingLeft: Math.max(insets.left, 8), paddingRight: Math.max(insets.right, 8) };
  return (
    <View style={[styles.page, styles.black]} {...overlay.touches} onLayout={({ nativeEvent: { layout } }) => setSize({ width: layout.width, height: layout.height })}>
      <StatusBar hidden />
      <NavigationBar hidden />
      {width > 0 && <ScrollView
        key={pages}
        scrollEnabled={!zoomed} horizontal pagingEnabled showsHorizontalScrollIndicator={false} contentOffset={start} onScroll={scrolled} scrollEventThrottle={16}
      >
        {cameras.map((c) => <Zoom key={c.id} width={width} height={height} ratio={pictureRatio(c)} onZoomed={setZoomed}>{page(c)}</Zoom>)}
      </ScrollView>}
      <Animated.View {...overlay.controls} style={[styles.top, sides, { opacity: overlay.opacity, paddingTop: insets.top }, overlay.slide(-SLIDE)]}>
        <IconButton icon="close" label="Back to all cameras" onPress={onClose} />
        <Text style={styles.name} numberOfLines={1}>{camera.name}</Text>
        {state.active && <Text style={styles.badge}>Recording</Text>}
      </Animated.View>
      <Animated.View {...overlay.controls} style={[styles.bottom, sides, { opacity: overlay.opacity, paddingBottom: Math.max(insets.bottom, 8) }, overlay.slide(SLIDE)]}>
        {playback && <CameraBar server={server} camera={camera} playback={playback} state={state} sound={sound === camera.id}
          onSound={(on) => onSound(on ? camera.id : undefined)} onDragging={setDragging} />}
      </Animated.View>
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1 },
  black: { backgroundColor: '#000' },
  picture: { pointerEvents: 'none' },
  top: { position: 'absolute', top: 0, left: 0, right: 0, flexDirection: 'row', alignItems: 'center', gap: 8, backgroundColor: 'rgba(0, 0, 0, 0.6)' },
  name: { flexShrink: 1, color: colors.text, fontSize: 18, fontWeight: '600' },
  badge: { borderRadius: 6, overflow: 'hidden', paddingHorizontal: 8, paddingVertical: 2, backgroundColor: 'rgba(245, 158, 11, 0.2)', color: '#fcd34d', fontSize: 12, fontWeight: '500' },
  bottom: { position: 'absolute', bottom: 0, left: 0, right: 0, paddingTop: 4, backgroundColor: 'rgba(0, 0, 0, 0.6)' },
});

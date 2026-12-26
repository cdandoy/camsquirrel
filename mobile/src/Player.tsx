import MaterialCommunityIcons from '@expo/vector-icons/MaterialCommunityIcons';
import { NavigationBar } from 'expo-navigation-bar';
import { StatusBar } from 'expo-status-bar';
import { useVideoPlayer, VideoView } from 'expo-video';
import { useEffect, useState } from 'react';
import { ActivityIndicator, Pressable, StyleSheet, Text, useWindowDimensions, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { getSegments, playlist, type MotionEvent } from './api';
import { colors, shared } from './theme';

/** Before and after the motion. */
const MARGIN_MS = 5000;
/** A recording is available when its file is complete. */
const RECORDING_WAIT_MS = 30_000;

/** The recording of a motion. It starts some seconds before `at`. */
export function Player({ server, event, at, name, onClose }: { server: string; event: MotionEvent; at: number; name: string; onClose: () => void }) {
  const [problem, setProblem] = useState<string>();
  const [ready, setReady] = useState(false);
  const player = useVideoPlayer(null);
  const { width, height } = useWindowDimensions();
  const insets = useSafeAreaInsets();
  const landscape = width > height;

  useEffect(() => {
    let current = true;
    let start = 0;
    let started = false;
    const status = player.addListener('statusChange', ({ status, error }) => {
      if (error) setProblem('This recording cannot be played.');
      if (status !== 'readyToPlay' || started) return;
      started = true;
      if (start > 0) player.currentTime = start;
      player.play();
      setReady(true);
    });
    const from = event.startedAt - MARGIN_MS;
    // Not the future: the playlist would then stay open.
    const to = Math.min(event.endedAt + MARGIN_MS, Date.now() - 1000);
    (async () => {
      const segments = await getSegments(server, event.cameraId, from, to);
      if (!current) return;
      if (!segments.length) {
        return setProblem(Date.now() - event.startedAt < RECORDING_WAIT_MS ? 'The recording comes in some seconds.' : 'There is no recording of this motion.');
      }
      // The player does not know about gaps between the files.
      for (const s of segments) start += Math.min(s.durationMs, Math.max(0, at - MARGIN_MS - s.startedAt)) / 1000;
      const source = await playlist(server, event.cameraId, from, to);
      if (current) await player.replaceAsync(source);
    })().catch((e) => current && setProblem(e instanceof Error ? e.message : String(e)));
    return () => { current = false; status.remove(); };
  }, [server, event, at, player]);

  const close = (
    <Pressable accessibilityRole="button" accessibilityLabel="Close" onPress={onClose} hitSlop={8}
      style={[styles.close, landscape && [styles.floating, { top: 12, left: Math.max(insets.left, 12) }]]}>
      <MaterialCommunityIcons name="close" size={26} color={colors.text} />
    </Pressable>
  );
  return (
    <View style={[StyleSheet.absoluteFill, styles.page]} accessibilityViewIsModal>
      <StatusBar hidden={landscape} style="light" />
      <NavigationBar hidden={landscape} style="light" />
      {!landscape && (
        <View style={[styles.bar, { paddingTop: insets.top }]}>
          {close}
          <Text style={[shared.text, styles.name]} numberOfLines={1}>{name}</Text>
          <Text style={[shared.muted, styles.time]}>{new Date(at).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'medium' })}</Text>
        </View>
      )}
      <View style={[styles.video, !landscape && { paddingBottom: insets.bottom }]}>
        {problem ? <Text style={[shared.muted, styles.problem]} accessibilityRole="alert">{problem}</Text> : (
          <>
            <VideoView player={player} style={styles.view} contentFit="contain" nativeControls={ready} allowsPictureInPicture={false}
              buttonOptions={{ showSubtitles: false, showSettings: false }} fullscreenOptions={{ enable: false }} />
            {!ready && <ActivityIndicator color={colors.accent} size="large" style={StyleSheet.absoluteFill} />}
          </>
        )}
      </View>
      {landscape && close}
    </View>
  );
}

const styles = StyleSheet.create({
  page: { backgroundColor: '#000' },
  bar: { flexDirection: 'row', alignItems: 'center', gap: 4, paddingRight: 16, backgroundColor: colors.panel },
  close: { width: 52, height: 48, alignItems: 'center', justifyContent: 'center' },
  floating: { position: 'absolute', width: 48, borderRadius: 24, backgroundColor: 'rgba(0, 0, 0, 0.5)' },
  name: { flexShrink: 1, fontWeight: '600' },
  time: { marginLeft: 'auto', fontVariant: ['tabular-nums'] },
  video: { flex: 1, justifyContent: 'center' },
  view: { flex: 1 },
  problem: { textAlign: 'center', padding: 24 },
});

import MaterialCommunityIcons from '@expo/vector-icons/MaterialCommunityIcons';
import { useState, type ComponentProps } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { RTCView } from 'react-native-webrtc';
import type { Camera } from './api';
import type { Feed } from './LiveConnection';
import { colors, shared } from './theme';

const STATES = { OFFLINE: 'This camera does not answer.', LOGIN_REFUSED: 'This camera refuses its login.', DISABLED: 'This camera is off.' };

/** The picture of a camera, or the reason why there is none. */
export function FeedView({ camera, feed }: { camera: Camera; feed?: Feed }) {
  return (
    <View style={styles.box}>
      {camera.state !== 'ONLINE' ? <Message text={STATES[camera.state]} />
        : feed?.url ? <Picture key={feed.url} url={feed.url} />
        : <Message text="Connecting…" error={feed?.error} />}
    </View>
  );
}

function Picture({ url }: { url: string }) {
  const [playing, setPlaying] = useState(false);
  return (
    <>
      <RTCView streamURL={url} objectFit="contain" style={StyleSheet.absoluteFill} onDimensionsChange={() => setPlaying(true)} />
      {!playing && <Message text="Connecting…" />}
    </>
  );
}

export function Message({ text, error }: { text: string; error?: string }) {
  return (
    <View style={styles.message}>
      <Text style={shared.muted}>{text}</Text>
      {error && <Text style={[shared.error, styles.error]}>{error}</Text>}
    </View>
  );
}

/** Over a picture. */
export function IconButton({ icon, label, disabled, onPress }: { icon: ComponentProps<typeof MaterialCommunityIcons>['name']; label: string; disabled?: boolean; onPress: () => void }) {
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={label} accessibilityState={{ disabled }} disabled={disabled} onPress={onPress} style={[styles.button, disabled && styles.disabled]}>
      <MaterialCommunityIcons name={icon} size={26} color={colors.text} />
    </Pressable>
  );
}

export function SoundButton({ camera, on, onPress }: { camera: string; on: boolean; onPress: () => void }) {
  return (
    <Pressable accessibilityRole="switch" accessibilityLabel={`Sound of ${camera}`} accessibilityState={{ checked: on }} onPress={onPress} style={styles.sound}>
      <View style={styles.soundIcon}><MaterialCommunityIcons name={on ? 'volume-high' : 'volume-off'} size={20} color={on ? colors.accent : colors.text} /></View>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  box: { flex: 1, backgroundColor: '#000', overflow: 'hidden' },
  message: { ...StyleSheet.absoluteFill, alignItems: 'center', justifyContent: 'center', padding: 24, backgroundColor: '#000' },
  error: { marginTop: 8, textAlign: 'center' },
  button: { width: 40, height: 44, alignItems: 'center', justifyContent: 'center' },
  disabled: { opacity: 0.35 },
  sound: { width: 48, height: 48, alignItems: 'center', justifyContent: 'center' },
  soundIcon: { width: 34, height: 34, borderRadius: 17, alignItems: 'center', justifyContent: 'center', backgroundColor: 'rgba(0, 0, 0, 0.5)' },
});

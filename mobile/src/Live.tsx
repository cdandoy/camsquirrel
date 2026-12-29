import { useCallback, useEffect, useState } from 'react';
import { StyleSheet, Text, useWindowDimensions, View } from 'react-native';
import { StatusBar } from 'expo-status-bar';
import { ApiError, getCameras, getNamePosition, type Camera, type Corner } from './api';
import { LiveCamera } from './LiveCamera';
import { LiveConnection, type Feed } from './LiveConnection';
import { LiveGrid } from './LiveGrid';
import { shared } from './theme';
import { TopBar, type Session } from './TopBar';

const REFRESH_MS = 5000;

/** For all cameras, and for one. `selected`: the open camera, or the last one. */
export interface Feeds {
  cameras: Camera[];
  feeds: Record<string, Feed>;
  selected?: string;
  /** The only camera with sound. */
  sound?: string;
  onSound: (camera?: string) => void;
}

/** All cameras. A touch on one of them shows only this one, on the full screen. */
export function Live({ session }: { session: Session }) {
  const { server, onSignedOut } = session;
  const [cameras, setCameras] = useState<Camera[]>();
  const [namePosition, setNamePosition] = useState<Corner>('TOP_LEFT');
  const [feeds, setFeeds] = useState<Record<string, Feed>>({});
  const [selected, setSelected] = useState<string>();
  /** Only the selected camera is visible. */
  const [open, setOpen] = useState(false);
  /** The open camera plays its recordings. */
  const [recorded, setRecorded] = useState(false);
  const [sound, setSound] = useState<string>();
  const [error, setError] = useState<string>();
  const { width, height } = useWindowDimensions();
  const landscape = width > height;

  const load = useCallback(() => getCameras(server).then((c) => { setCameras(c.filter((x) => x.state !== 'DISABLED')); setError(undefined); }, (e) => {
    if (e instanceof ApiError && e.status === 401) onSignedOut();
    else setError(e instanceof Error ? e.message : String(e));
  }), [server, onSignedOut]);
  useEffect(() => {
    load();
    getNamePosition(server).then(setNamePosition, () => {}); // Then the names are at the top left.
    const timer = setInterval(load, REFRESH_MS);
    return () => clearInterval(timer);
  }, [server, load]);

  const onFeed = useCallback((camera: string, feed: Feed) => setFeeds((f) => ({ ...f, [camera]: feed })), []);
  const index = cameras?.findIndex((c) => c.id === selected) ?? -1;
  const single = open && index >= 0;
  // Of one camera, also the next and the previous one: a swipe shows them at once.
  const connected = cameras?.filter((c, i) => c.state === 'ONLINE' && (!single || (!recorded && Math.abs(i - index) <= 1))) ?? [];

  /** The sound belongs to the visible picture. */
  const select = useCallback((camera: string) => { setSelected(camera); setSound((s) => s && camera); }, []);
  const close = useCallback(() => { setOpen(false); setRecorded(false); }, []);

  const shown: Feeds = { cameras: cameras ?? [], feeds, selected, sound, onSound: setSound };
  return (
    <View style={styles.page}>
      {connected.map((c) => <LiveConnection key={c.id} server={server} camera={c.id} sound={sound === c.id} onFeed={onFeed} onSignedOut={onSignedOut} />)}
      {single ? <LiveCamera {...shown} server={server} camera={cameras![index]} onSelect={select} onRecorded={setRecorded} onClose={close} /> : (
        <View style={[styles.page, landscape && styles.row]}>
          <StatusBar hidden={landscape} style="light" />
          <TopBar screen="live" session={session} onError={setError} side={landscape} />
          <View style={styles.page}>
            {error && <Text style={[shared.error, styles.error]} accessibilityRole="alert">{error}</Text>}
            {cameras?.length ? <LiveGrid {...shown} onOpen={(c) => { select(c); setOpen(true); }} namePosition={namePosition} landscape={landscape} />
              : <View style={styles.center}><Text style={shared.muted}>{cameras ? 'No camera is on.' : error ? '' : 'Loading…'}</Text></View>}
          </View>
        </View>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1 },
  row: { flexDirection: 'row' },
  center: { flex: 1, alignItems: 'center', justifyContent: 'center', padding: 24 },
  error: { padding: 12 },
});

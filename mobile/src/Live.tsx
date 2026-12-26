import { useCallback, useEffect, useState } from 'react';
import { StyleSheet, Text, useWindowDimensions, View } from 'react-native';
import { ApiError, getCameras, getNamePosition, type Camera, type Corner } from './api';
import { LiveConnection, type Feed } from './LiveConnection';
import { LivePager } from './LivePager';
import { LiveStack } from './LiveStack';
import { shared } from './theme';
import { TopBar, type Session } from './TopBar';

const REFRESH_MS = 5000;

/** What the two layouts share. `selected`: the camera of the full screen, and the first visible one of the list. */
export interface Feeds {
  cameras: Camera[];
  feeds: Record<string, Feed>;
  selected?: string;
  onSelect: (camera: string) => void;
  /** The only camera with sound. */
  sound?: string;
  onSound: (camera?: string) => void;
}

/** Portrait: all cameras, one below the other. Landscape: one camera on the full screen. */
export function Live({ session }: { session: Session }) {
  const { server, onSignedOut } = session;
  const [cameras, setCameras] = useState<Camera[]>();
  const [namePosition, setNamePosition] = useState<Corner>('TOP_LEFT');
  const [feeds, setFeeds] = useState<Record<string, Feed>>({});
  const [selected, setSelected] = useState<string>();
  const [sound, setSound] = useState<string>();
  const [error, setError] = useState<string>();
  const { width, height } = useWindowDimensions();
  const landscape = width > height;

  const load = useCallback(() => getCameras(server).then((c) => { setCameras(c); setError(undefined); }, (e) => {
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
  const index = Math.max(0, cameras?.findIndex((c) => c.id === selected) ?? 0);
  // On the full screen, also the next and the previous one: a swipe shows them at once.
  const connected = cameras?.filter((c, i) => c.state === 'ONLINE' && (!landscape || Math.abs(i - index) <= 1)) ?? [];

  const shown: Feeds = { cameras: cameras ?? [], feeds, selected: cameras?.[index]?.id, onSelect: setSelected, sound,
    // The full screen then opens with the camera that the person hears.
    onSound: (camera) => { setSound(camera); if (camera) setSelected(camera); } };
  return (
    <View style={styles.page}>
      {connected.map((c) => <LiveConnection key={c.id} server={server} camera={c.id} sound={sound === c.id} onFeed={onFeed} onSignedOut={onSignedOut} />)}
      {!landscape && <TopBar screen="live" session={session} onError={setError} />}
      {error && !landscape && <Text style={[shared.error, styles.error]} accessibilityRole="alert">{error}</Text>}
      {!cameras?.length ? <View style={styles.center}><Text style={shared.muted}>{cameras ? 'There is no camera.' : error && !landscape ? '' : error ?? 'Loading…'}</Text></View>
        : landscape ? <LivePager {...shown} />
        : <LiveStack {...shown} namePosition={namePosition} />}
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1 },
  center: { flex: 1, alignItems: 'center', justifyContent: 'center', padding: 24 },
  error: { padding: 12 },
});

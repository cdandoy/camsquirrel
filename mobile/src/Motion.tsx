import MaterialCommunityIcons from '@expo/vector-icons/MaterialCommunityIcons';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AppState, BackHandler, FlatList, Image, Pressable, StyleSheet, Text, useWindowDimensions, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { ApiError, getCameras, getEvents, type Camera, type MotionEvent, type Photo, type Thing } from './api';
import { Player } from './Player';
import { colors, shared } from './theme';
import { TopBar, type Session } from './TopBar';

const REFRESH_MS = 5000;
/** Then the recording of the event is complete, and so are its photos. */
const PHOTO_WAIT_MS = 30_000;
const CARD_WIDTH = 340;

const THINGS: Record<Thing, { label: string; plural: string; icon: 'account' | 'paw' | 'car' }> = {
  PERSON: { label: 'Person', plural: 'People', icon: 'account' },
  PET: { label: 'Pet', plural: 'Pets', icon: 'paw' },
  CAR: { label: 'Car', plural: 'Cars', icon: 'car' },
};
const ALL_THINGS = Object.keys(THINGS) as Thing[];

/** What at least one photo of the motion shows. */
const thingsOf = (event: MotionEvent) => ALL_THINGS.filter((t) => event.photos.some((p) => p.things?.includes(t)));

const midnight = (daysAgo: number) => { const d = new Date(); return new Date(d.getFullYear(), d.getMonth(), d.getDate() - daysAgo); };

function formatDuration(ms: number) {
  const seconds = Math.max(1, Math.round(ms / 1000));
  return seconds < 60 ? `${seconds} s` : `${Math.floor(seconds / 60)} min ${seconds % 60} s`;
}

/** The motions of one day, with their photos. A touch plays the recording. */
export function Motion({ session }: { session: Session }) {
  const { server, onScreen, onSignedOut } = session;
  const [cameras, setCameras] = useState<Camera[]>();
  /** The first moment of the day. */
  const [day, setDay] = useState(() => midnight(0).getTime());
  const [show, setShow] = useState<Thing>();
  const [events, setEvents] = useState<MotionEvent[]>();
  const [error, setError] = useState<string>();
  const [playing, setPlaying] = useState<{ event: MotionEvent; at: number }>();
  const { width } = useWindowDimensions();
  const insets = useSafeAreaInsets();
  // Another number makes a new list, which starts at the top. So it does not change behind the player.
  const shownColumns = useRef(1);
  if (!playing) shownColumns.current = Math.max(1, Math.floor(width / CARD_WIDTH));
  const columns = shownColumns.current;

  useEffect(() => {
    if (playing) return;
    let current = true;
    const next = new Date(day);
    next.setDate(next.getDate() + 1);
    const load = () => {
      if (AppState.currentState !== 'active') return;
      Promise.all([getCameras(server), getEvents(server, day, next.getTime())]).then(([c, e]) => {
        if (!current) return;
        setCameras(c);
        setEvents(e);
        setError(undefined);
      }, (e) => {
        if (!current) return;
        if (e instanceof ApiError && e.status === 401) onSignedOut();
        else setError(e instanceof Error ? e.message : String(e));
      });
    };
    load();
    const timer = setInterval(load, REFRESH_MS);
    const state = AppState.addEventListener('change', load);
    return () => { current = false; clearInterval(timer); state.remove(); };
  }, [server, day, playing, onSignedOut]);

  // The Back button of Android: from the player to the list, and from the list to Live.
  useEffect(() => {
    const back = BackHandler.addEventListener('hardwareBackPress', () => {
      if (playing) setPlaying(undefined);
      else onScreen('live');
      return true;
    });
    return () => back.remove();
  }, [playing, onScreen]);

  const move = (days: number) => {
    const d = new Date(day);
    d.setDate(d.getDate() + days);
    setDay(d.getTime());
    setEvents(undefined);
  };
  const names = useMemo(() => new Map(cameras?.map((c) => [c.id, c.name])), [cameras]);
  const shown = useMemo(() => events?.filter((e) => names.has(e.cameraId) && (!show || thingsOf(e).includes(show))), [events, names, show]);
  const play = useCallback((event: MotionEvent, at: number) => setPlaying({ event, at }), []);
  const today = midnight(0).getTime();
  const title = day >= today ? 'Today' : day === midnight(1).getTime() ? 'Yesterday' : new Date(day).toLocaleDateString(undefined, { weekday: 'short', day: 'numeric', month: 'short' });
  return (
    <View style={styles.page}>
      {/* It stays, so that the list keeps its position. */}
      <View style={styles.page} importantForAccessibility={playing ? 'no-hide-descendants' : 'auto'} accessibilityElementsHidden={!!playing}>
        <TopBar screen="motion" session={session} onError={setError}>
          <View style={styles.day}>
            <IconButton icon="chevron-left" label="Previous day" onPress={() => move(-1)} />
            <Text style={[shared.text, styles.dayText]} numberOfLines={1}>{title}</Text>
            <IconButton icon="chevron-right" label="Next day" disabled={day >= today} onPress={() => move(1)} />
          </View>
        </TopBar>
        <View style={[styles.filters, { paddingLeft: insets.left + 12 }]}>
          <Chip label="All" selected={!show} onPress={() => setShow(undefined)} />
          {ALL_THINGS.map((t) => <Chip key={t} label={THINGS[t].plural} selected={show === t} onPress={() => setShow(t)} />)}
        </View>
        {error && <Text style={[shared.error, styles.error]} accessibilityRole="alert">{error}</Text>}
        <FlatList
          key={columns} numColumns={columns} data={shown ?? []} keyExtractor={(e) => String(e.id)}
          contentContainerStyle={{ gap: 12, paddingTop: 4, paddingLeft: insets.left + 12, paddingRight: insets.right + 12, paddingBottom: insets.bottom + 12 }}
          columnWrapperStyle={columns > 1 ? { gap: 12 } : undefined}
          renderItem={({ item }) => <Card server={server} event={item} name={names.get(item.cameraId)!} show={show} columns={columns} onPlay={play} />}
          ListEmptyComponent={<Text style={[shared.muted, styles.empty]}>{!shown ? (error ? '' : 'Loading…') : show ? 'No such motion on this day.' : 'No motion on this day.'}</Text>}
        />
      </View>
      {playing && <Player server={server} event={playing.event} at={playing.at} name={names.get(playing.event.cameraId) ?? ''} onClose={() => setPlaying(undefined)} />}
    </View>
  );
}

function Card({ server, event, name, show, columns, onPlay }: {
  server: string; event: MotionEvent; name: string; show?: Thing; columns: number; onPlay: (event: MotionEvent, at: number) => void;
}) {
  // First the photo that shows what the user looks for, then one that shows anything.
  const find = (test: (p: Photo) => boolean | undefined) => event.photos.find(test);
  const photo = find((p) => !!show && p.things?.includes(show)) ?? find((p) => !!p.things?.length) ?? event.photos[0];
  const at = photo?.takenAt ?? event.startedAt;
  const time = new Date(at).toLocaleTimeString();
  const things = thingsOf(event);
  return (
    <Pressable accessibilityRole="button" disabled={event.video === false} accessibilityLabel={`${event.video === false ? 'Only photos of' : 'Play'} ${name} at ${time}${things.map((t) => `, ${THINGS[t].label.toLowerCase()}`).join('')}`}
      onPress={() => onPlay(event, at)} style={({ pressed }) => [styles.card, { maxWidth: `${100 / columns}%` }, pressed && styles.pressed]}>
      <View style={styles.photo}>
        {photo ? <Image source={{ uri: `${server}/api/photos/${photo.id}.jpg` }} style={StyleSheet.absoluteFill} resizeMode="contain" />
          : <Text style={shared.muted}>{Date.now() - event.startedAt < PHOTO_WAIT_MS ? 'The photo comes in some seconds' : 'No photo'}</Text>}
        {event.video !== false && <View style={styles.play}><MaterialCommunityIcons name="play" size={22} color="#fff" /></View>}
      </View>
      <View style={styles.caption}>
        <Text style={[shared.text, styles.name]} numberOfLines={1}>{name}</Text>
        {things.map((t) => <MaterialCommunityIcons key={t} name={THINGS[t].icon} size={18} color={colors.accent} />)}
        <Text style={[shared.muted, styles.time]}>{time} · {formatDuration(event.endedAt - event.startedAt)}</Text>
      </View>
    </Pressable>
  );
}

function IconButton({ icon, label, disabled, onPress }: { icon: 'chevron-left' | 'chevron-right'; label: string; disabled?: boolean; onPress: () => void }) {
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={label} accessibilityState={{ disabled }} disabled={disabled} onPress={onPress} style={[styles.iconButton, disabled && { opacity: 0.3 }]}>
      <MaterialCommunityIcons name={icon} size={28} color={colors.text} />
    </Pressable>
  );
}

function Chip({ label, selected, onPress }: { label: string; selected: boolean; onPress: () => void }) {
  return (
    <Pressable accessibilityRole="button" accessibilityState={{ selected }} onPress={onPress} hitSlop={6} style={[styles.chip, selected && styles.chipOn]}>
      <Text style={[styles.chipText, selected && { color: colors.onAccent }]}>{label}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1 },
  day: { flex: 1, flexDirection: 'row', alignItems: 'center', justifyContent: 'flex-end' },
  dayText: { minWidth: 96, textAlign: 'center' },
  iconButton: { width: 48, height: 48, alignItems: 'center', justifyContent: 'center' },
  filters: { flexDirection: 'row', gap: 8, paddingVertical: 10, paddingRight: 12 },
  chip: { minHeight: 34, justifyContent: 'center', borderRadius: 17, borderWidth: 1, borderColor: colors.line, backgroundColor: colors.panel, paddingHorizontal: 14 },
  chipOn: { backgroundColor: colors.accent, borderColor: colors.accent },
  chipText: { color: colors.text, fontSize: 14 },
  error: { paddingHorizontal: 12, paddingBottom: 8 },
  empty: { textAlign: 'center', paddingTop: 64 },
  card: { flex: 1, borderRadius: 12, overflow: 'hidden', borderWidth: 1, borderColor: colors.line, backgroundColor: colors.panel },
  pressed: { opacity: 0.7 },
  photo: { aspectRatio: 16 / 9, backgroundColor: '#000', alignItems: 'center', justifyContent: 'center' },
  play: { position: 'absolute', right: 8, bottom: 8, width: 34, height: 34, borderRadius: 17, alignItems: 'center', justifyContent: 'center', backgroundColor: 'rgba(0, 0, 0, 0.55)' },
  caption: { flexDirection: 'row', alignItems: 'center', gap: 8, paddingHorizontal: 12, paddingVertical: 10 },
  name: { flexShrink: 1, fontWeight: '600' },
  time: { marginLeft: 'auto', fontVariant: ['tabular-nums'] },
});

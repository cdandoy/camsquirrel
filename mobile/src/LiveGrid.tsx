import { useMemo, useRef, useState, type ComponentRef } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { pictureRatio, type Camera, type Corner } from './api';
import { arrange } from './autoLayout';
import { FeedView, SoundButton } from './FeedView';
import type { Feeds } from './Live';
import { colors } from './theme';

/** Of the cells: that of the pictures if they are all the same, otherwise the usual one. */
function commonRatio(cameras: Camera[]) {
  const [first, ...others] = cameras.filter((c) => c.stream).map(pictureRatio);
  return first && others.every((r) => Math.abs(r - first) < 0.01) ? first : 16 / 9;
}

/** All cameras, as large as possible without scrolling. A touch opens one. `selected`: the last open one. */
export function LiveGrid({ cameras, feeds, selected, sound, onSound, onOpen, namePosition, landscape }: Feeds & {
  onOpen: (camera: string) => void; namePosition: Corner; landscape: boolean;
}) {
  const insets = useSafeAreaInsets();
  const scroll = useRef<ComponentRef<typeof ScrollView>>(null);
  const placed = useRef(false);
  const [area, setArea] = useState({ width: 0, height: 0 });
  const space = { width: area.width - (landscape ? insets.right : 0), height: area.height - insets.bottom };
  const ratio = commonRatio(cameras);
  const { tiles, height } = useMemo(() => arrange(cameras.length, space, ratio), [cameras.length, space.width, space.height, ratio]);
  const top = landscape ? Math.max(0, (space.height - height) / 2) : 0;
  const name = { ...(namePosition.startsWith('TOP') ? { top: 0 } : { bottom: 0 }), ...(namePosition.endsWith('LEFT') ? { left: 0 } : { right: 0 }) };

  /** Back from one camera: this one is visible. */
  function place() {
    const tile = tiles[cameras.findIndex((c) => c.id === selected)];
    if (placed.current || !area.width) return;
    placed.current = true;
    if (tile && tile.top + tile.height > space.height) scroll.current?.scrollTo({ y: tile.top, animated: false });
  }
  return (
    <ScrollView ref={scroll} style={styles.page} onLayout={({ nativeEvent: { layout } }) => setArea({ width: layout.width, height: layout.height })}
      onContentSizeChange={place} contentContainerStyle={{ height: top + height + insets.bottom }}>
      {area.width > 0 && cameras.map((c, i) => (
        <View key={c.id} style={[styles.tile, tiles[i], { top: top + tiles[i].top }]}>
          <Pressable accessibilityRole="button" accessibilityLabel={`Show only ${c.name}`} style={styles.page} onPress={() => onOpen(c.id)}>
            <FeedView camera={c} feed={feeds[c.id]} />
          </Pressable>
          <View style={[styles.name, name]}><Text style={styles.nameText} numberOfLines={1}>{c.name}</Text></View>
          {c.state === 'ONLINE' && c.stream?.audioCodec && (
            <View style={[styles.sound, namePosition === 'BOTTOM_RIGHT' ? { left: 0 } : { right: 0 }]}>
              <SoundButton camera={c.name} on={sound === c.id} onPress={() => onSound(sound === c.id ? undefined : c.id)} />
            </View>
          )}
        </View>
      ))}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1 },
  tile: { position: 'absolute' },
  name: { position: 'absolute', pointerEvents: 'none', maxWidth: '75%', margin: 6, paddingHorizontal: 8, paddingVertical: 3, borderRadius: 6, backgroundColor: 'rgba(0, 0, 0, 0.55)' },
  nameText: { color: colors.text, fontSize: 14, fontWeight: '600' },
  sound: { position: 'absolute', bottom: 0 },
});

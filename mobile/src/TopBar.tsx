import MaterialCommunityIcons from '@expo/vector-icons/MaterialCommunityIcons';
import { useState, type ReactNode } from 'react';
import { Modal, Pressable, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { signOut, type User } from './api';
import { colors, shared } from './theme';

export type Screen = 'live' | 'motion';
export interface Session {
  server: string;
  user: User;
  onScreen: (screen: Screen) => void;
  onSignedOut: () => void;
}

const SCREENS: { id: Screen; label: string; icon: 'view-grid-outline' | 'motion-sensor' }[] = [
  { id: 'live', label: 'Live', icon: 'view-grid-outline' }, { id: 'motion', label: 'Motion', icon: 'motion-sensor' },
];

/** Stays at the top, with the menu. `side`: at the left, where a phone in landscape has more space. */
export function TopBar({ screen, session: { server, user, onScreen, onSignedOut }, onError, side = false, children }: {
  screen: Screen; session: Session; onError: (message: string) => void; side?: boolean; children?: ReactNode;
}) {
  const [menu, setMenu] = useState(false);
  const insets = useSafeAreaInsets();

  function leave() {
    setMenu(false);
    signOut(server).then(onSignedOut, (e) => onError(e instanceof Error ? e.message : String(e)));
  }
  return (
    <View style={[styles.bar, { paddingTop: insets.top, paddingLeft: insets.left }, side ? styles.side : { paddingRight: insets.right }]}>
      <Pressable accessibilityRole="button" accessibilityLabel="Menu" onPress={() => setMenu(true)} style={styles.menuButton}>
        <MaterialCommunityIcons name="menu" size={26} color={colors.text} />
      </Pressable>
      {children}
      <Modal visible={menu} transparent animationType="fade" onRequestClose={() => setMenu(false)} supportedOrientations={['portrait', 'landscape']}>
        <Pressable accessibilityLabel="Close the menu" style={styles.backdrop} onPress={() => setMenu(false)} />
        <View style={[styles.menu, { top: insets.top + 52, left: insets.left + 8 }]}>
          <View style={styles.menuHead}>
            <Text style={shared.text}>{user.name}</Text>
            <Text style={shared.muted}>{server}</Text>
          </View>
          {SCREENS.map(({ id, label, icon }) => (
            <Pressable key={id} accessibilityRole="button" accessibilityState={{ selected: id === screen }} style={[styles.menuItem, id === screen && styles.current]}
              onPress={() => { setMenu(false); onScreen(id); }}>
              <MaterialCommunityIcons name={icon} size={20} color={id === screen ? colors.accent : colors.text} />
              <Text style={[shared.text, id === screen && { color: colors.accent }]}>{label}</Text>
            </Pressable>
          ))}
          <Pressable accessibilityRole="button" onPress={leave} style={[styles.menuItem, styles.last]}>
            <MaterialCommunityIcons name="logout" size={20} color={colors.text} />
            <Text style={shared.text}>Sign out</Text>
          </Pressable>
        </View>
      </Modal>
    </View>
  );
}

const styles = StyleSheet.create({
  bar: { flexDirection: 'row', alignItems: 'center', backgroundColor: colors.panel, borderBottomWidth: StyleSheet.hairlineWidth, borderBottomColor: colors.line },
  side: { flexDirection: 'column', borderBottomWidth: 0, borderRightWidth: StyleSheet.hairlineWidth, borderRightColor: colors.line },
  menuButton: { width: 52, height: 48, alignItems: 'center', justifyContent: 'center' },
  backdrop: { ...StyleSheet.absoluteFill, backgroundColor: 'rgba(0, 0, 0, 0.5)' },
  menu: { position: 'absolute', minWidth: 240, borderRadius: 12, borderWidth: 1, borderColor: colors.line, backgroundColor: colors.panel, overflow: 'hidden' },
  menuHead: { gap: 2, padding: 16, borderBottomWidth: 1, borderBottomColor: colors.line },
  menuItem: { flexDirection: 'row', alignItems: 'center', gap: 12, minHeight: 48, paddingHorizontal: 16 },
  current: { backgroundColor: colors.raised },
  last: { borderTopWidth: 1, borderTopColor: colors.line },
});

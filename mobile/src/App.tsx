import { NavigationBar } from 'expo-navigation-bar';
import { StatusBar } from 'expo-status-bar';
import { useCallback, useEffect, useState } from 'react';
import { ActivityIndicator, Linking, Platform, Pressable, StyleSheet, Text, View } from 'react-native';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';
import { currentUser, isNewLink, parseCode, savedServer, savedSession, type Code, type User } from './api';
import { Join } from './Join';
import { Live } from './Live';
import { Motion } from './Motion';
import { Scanner } from './Scanner';
import { SignIn } from './SignIn';
import { colors, shared } from './theme';
import type { Screen } from './TopBar';

export function App() {
  return (
    <SafeAreaProvider>
      <StatusBar style="light" />
      <NavigationBar style="light" />
      <View style={styles.page}><Content /></View>
    </SafeAreaProvider>
  );
}

function Content() {
  const [server, setServer] = useState('');
  /** undefined: not known yet. */
  const [user, setUser] = useState<User | null>();
  const [error, setError] = useState<string>();
  const [screen, setScreen] = useState<Screen>('live');
  const [scanning, setScanning] = useState(false);
  /** `ask`: another app sent it, so the person must agree. */
  const [code, setCode] = useState<Code & { ask: boolean }>();

  const start = useCallback(async () => {
    setError(undefined);
    try {
      const saved = await savedServer();
      if (!saved) return setUser(null);
      setServer(saved);
      const signedIn = await currentUser(saved);
      // A session from before version 0.2: the video player cannot use it.
      setUser(Platform.OS === 'android' && !await savedSession() ? null : signedIn);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }, []);
  useEffect(() => { start(); }, [start]);
  // The web page can open this app with a code.
  useEffect(() => {
    const open = async (url?: string | null) => {
      const found = url ? parseCode(url) : undefined;
      if (found && await isNewLink(found)) { setScanning(false); setCode({ ...found, ask: true }); }
    };
    Linking.getInitialURL().then(open, () => {});
    const links = Linking.addEventListener('url', (e) => open(e.url));
    return () => links.remove();
  }, []);
  const signedIn = (s: string, u: User) => { setServer(s); setError(undefined); setCode(undefined); setUser(u); };
  const signedOut = useCallback(() => { setUser(null); setScreen('live'); }, []);

  if (code && (user !== undefined || error)) {
    return (
      <SafeAreaView style={styles.page}>
        <Join key={code.token} code={code} ask={code.ask} user={user ?? null} onSignedIn={signedIn} onClose={() => setCode(undefined)} />
      </SafeAreaView>
    );
  }
  if (user) {
    const session = { server, user, onScreen: setScreen, onSignedOut: signedOut };
    // Only one at a time: the live pictures and their sound must stop.
    return screen === 'live' ? <Live session={session} /> : <Motion session={session} />;
  }
  if (user === null && scanning) {
    return <Scanner onCode={(c) => { setScanning(false); setCode({ ...c, ask: false }); }} onClose={() => setScanning(false)} />;
  }
  if (user === null) {
    return <SafeAreaView style={styles.page}><SignIn server={server} onSignedIn={signedIn} onScan={() => setScanning(true)} /></SafeAreaView>;
  }
  if (!error) return <View style={styles.center}><ActivityIndicator color={colors.accent} /></View>;
  return (
    <View style={styles.center}>
      <Text style={[shared.error, styles.error]} accessibilityRole="alert">{error}</Text>
      <Pressable accessibilityRole="button" style={shared.button} onPress={start}><Text style={shared.buttonText}>Try again</Text></Pressable>
      <Pressable accessibilityRole="button" style={styles.link} onPress={signedOut}><Text style={shared.muted}>Use another server</Text></Pressable>
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.page },
  center: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: 16, padding: 24 },
  error: { textAlign: 'center' },
  link: { minHeight: 44, justifyContent: 'center' },
});

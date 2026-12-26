import { useEffect, useRef, useState, type ReactNode } from 'react';
import { ActivityIndicator, BackHandler, KeyboardAvoidingView, Pressable, ScrollView, StyleSheet, Text } from 'react-native';
import { completeJoin, currentUser, joinState, saveServer, scanCode, type Code, type Join as JoinView, type User } from './api';
import { Field } from './SignIn';
import { colors, shared } from './theme';

const text = (e: unknown) => (e instanceof Error ? e.message : String(e));

/** Uses a QR code: signs this device in, or lets a new user choose a name and a password. */
export function Join({ code, ask, user, onSignedIn, onClose }: {
  code: Code; ask: boolean; user: User | null; onSignedIn: (server: string, user: User) => void; onClose: () => void;
}) {
  const { server } = code;
  const [agreed, setAgreed] = useState(!ask);
  const [join, setJoin] = useState<JoinView>();
  const [claim, setClaim] = useState('');
  const [name, setName] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  /** Of the form: the person can correct it. */
  const [error, setError] = useState<string>();
  /** The code does not work any more. */
  const [ended, setEnded] = useState<string>();
  const scanned = useRef(false);

  useEffect(() => {
    const back = BackHandler.addEventListener('hardwareBackPress', () => { onClose(); return true; });
    return () => back.remove();
  }, [onClose]);

  useEffect(() => {
    // One time: a second scan of the same code is refused.
    if (!agreed || user || scanned.current) return;
    scanned.current = true;
    scanCode(code).then((j) => { setClaim(j.claim ?? ''); setJoin(j); }, (e) => setEnded(text(e)));
  }, [agreed]);

  const state = join?.state;
  useEffect(() => {
    if (state !== 'NAMED' || ended) return;
    const timer = setInterval(() => joinState(server, claim).then(setJoin, (e) => setEnded(text(e))), 1500);
    return () => clearInterval(timer);
  }, [state, claim, ended]);
  useEffect(() => {
    if (state !== 'DONE') return;
    (async () => {
      const me = await currentUser(server);
      if (!me) throw new Error('The sign-in did not work. Ask for a new QR code.');
      await saveServer(server);
      onSignedIn(server, me);
    })().catch((e) => setEnded(text(e)));
  }, [state]);

  const isNew = join?.kind === 'NEW_USER';
  const disabled = busy || !password || (isNew && !name.trim());
  async function submit() {
    if (disabled) return;
    setBusy(true);
    setError(undefined);
    try {
      setJoin(await completeJoin(server, claim, isNew ? name : null, password));
    } catch (e) {
      setError(text(e));
    }
    setBusy(false);
  }

  const cancel = <Button second label="Cancel" onPress={onClose} />;
  if (user) {
    return (
      <Page title="Already signed in">
        <Text style={styles.text}>This device is signed in as {user.name}. Sign out first, then use the QR code.</Text>
        <Button label="Close" onPress={onClose} />
      </Page>
    );
  }
  if (!agreed) {
    return (
      <Page title="Sign in?">
        <Text style={styles.text}>Continue only if you have just scanned a QR code of CamSquirrel. This app then connects to {server}.</Text>
        <Button label="Continue" onPress={() => setAgreed(true)} />
        {cancel}
      </Page>
    );
  }
  if (ended) {
    return (
      <Page title="This does not work">
        <Text style={[shared.error, styles.text]} accessibilityRole="alert">{ended}</Text>
        <Button label="Close" onPress={onClose} />
      </Page>
    );
  }
  if (state === 'SCANNED') {
    return (
      <Page title={isNew ? 'Welcome to CamSquirrel' : `Hello, ${join!.name}`}>
        <Text style={[shared.muted, styles.text]}>{isNew ? 'Choose the name and the password that you use to sign in.' : 'Choose a new password.'}</Text>
        {isNew && <Field label="Name" value={name} onChangeText={setName} autoComplete="username-new" />}
        <Field label={isNew ? 'Password' : 'New password'} value={password} onChangeText={setPassword} secureTextEntry autoComplete="new-password" onSubmitEditing={submit} />
        {error && <Text style={shared.error} accessibilityRole="alert">{error}</Text>}
        <Button label={busy ? 'One moment…' : 'Continue'} disabled={disabled} onPress={submit} />
        {cancel}
      </Page>
    );
  }
  if (state === 'NAMED') {
    return (
      <Page title={`Welcome, ${join!.name}`}>
        <Text style={styles.text}>The administrator now chooses what you can see. This app continues by itself.</Text>
        <ActivityIndicator color={colors.accent} />
      </Page>
    );
  }
  return <Page title="Signing in…"><ActivityIndicator color={colors.accent} /></Page>;
}

function Page({ title, children }: { title: string; children: ReactNode }) {
  return (
    <KeyboardAvoidingView behavior="padding" style={styles.page}>
      <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <Text style={styles.title} accessibilityRole="header">{title}</Text>
        {children}
      </ScrollView>
    </KeyboardAvoidingView>
  );
}

function Button({ label, onPress, second, disabled }: { label: string; onPress: () => void; second?: boolean; disabled?: boolean }) {
  return (
    <Pressable accessibilityRole="button" disabled={disabled} onPress={onPress} style={[shared.button, second && shared.second, disabled && shared.disabled]}>
      <Text style={[shared.buttonText, second && shared.secondText]}>{label}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1 },
  content: { flexGrow: 1, justifyContent: 'center', gap: 16, padding: 24, width: '100%', maxWidth: 440, alignSelf: 'center' },
  title: { color: colors.text, fontSize: 24, fontWeight: '600', textAlign: 'center' },
  text: { color: colors.text, fontSize: 16, textAlign: 'center' },
});

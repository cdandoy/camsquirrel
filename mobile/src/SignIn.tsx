import { useEffect, useState } from 'react';
import { Image, KeyboardAvoidingView, Pressable, ScrollView, StyleSheet, Text, TextInput, View, type TextInputProps } from 'react-native';
import MaterialCommunityIcons from '@expo/vector-icons/MaterialCommunityIcons';
import { ApiError, saveServer, serverAddress, signIn, type User } from './api';
import { colors, shared } from './theme';

export function SignIn({ server, onSignedIn, onScan }: { server: string; onSignedIn: (server: string, user: User) => void; onScan: () => void }) {
  const [address, setAddress] = useState(server);
  const [name, setName] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [wait, setWait] = useState(0);

  useEffect(() => {
    if (wait <= 0) return;
    const timer = setTimeout(() => setWait(wait - 1), 1000);
    return () => clearTimeout(timer);
  }, [wait]);

  const disabled = busy || wait > 0 || !address.trim() || !name.trim() || !password;
  async function submit() {
    if (disabled) return;
    setBusy(true);
    setError(undefined);
    try {
      const checked = serverAddress(address);
      const user = await signIn(checked, name, password);
      await saveServer(checked);
      onSignedIn(checked, user);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
      setWait(e instanceof ApiError ? e.waitSeconds ?? 0 : 0);
      setBusy(false);
    }
  }

  return (
    <KeyboardAvoidingView behavior="padding" style={styles.page}>
      <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <Image source={require('../assets/icon.png')} style={styles.logo} accessibilityIgnoresInvertColors />
        <Text style={styles.title} accessibilityRole="header">CamSquirrel</Text>
        <Pressable accessibilityRole="button" onPress={onScan} style={[shared.button, styles.scan]}>
          <MaterialCommunityIcons name="qrcode-scan" size={20} color={colors.onAccent} />
          <Text style={shared.buttonText}>Scan QR code</Text>
        </Pressable>
        <Text style={[shared.muted, styles.hint]}>On the web page of CamSquirrel: Account, “Sign in on a mobile device”.</Text>
        <Text style={[shared.muted, styles.or]}>or with your password</Text>
        <Field label="Server" value={address} onChangeText={setAddress} placeholder="192.168.1.10" keyboardType="url" autoComplete="off" />
        <Field label="Name" value={name} onChangeText={setName} autoComplete="username" />
        <Field label="Password" value={password} onChangeText={setPassword} secureTextEntry autoComplete="current-password" onSubmitEditing={submit} />
        {error && <Text style={shared.error} accessibilityRole="alert">{error}</Text>}
        {wait > 0 && <Text style={shared.muted}>You can try again in {wait} {wait === 1 ? 'second' : 'seconds'}.</Text>}
        <Pressable testID="sign-in" accessibilityRole="button" disabled={disabled} onPress={submit} style={[shared.button, shared.second, disabled && shared.disabled]}>
          <Text style={[shared.buttonText, shared.secondText]}>{busy ? 'Signing in…' : 'Sign in'}</Text>
        </Pressable>
      </ScrollView>
    </KeyboardAvoidingView>
  );
}

export function Field({ label, ...input }: { label: string } & TextInputProps) {
  return (
    <View style={styles.field}>
      <Text style={shared.text}>{label}</Text>
      <TextInput accessibilityLabel={label} autoCapitalize="none" autoCorrect={false} placeholderTextColor="#64748b" style={styles.input} {...input} />
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1 },
  content: { flexGrow: 1, justifyContent: 'center', gap: 16, padding: 24, width: '100%', maxWidth: 440, alignSelf: 'center' },
  logo: { width: 80, height: 80, borderRadius: 18, alignSelf: 'center' },
  title: { color: colors.text, fontSize: 24, fontWeight: '600', textAlign: 'center', marginBottom: 8 },
  field: { gap: 6 },
  input: { minHeight: 48, borderRadius: 10, borderWidth: 1, borderColor: colors.line, backgroundColor: colors.panel, color: colors.text, fontSize: 16, paddingHorizontal: 12 },
  scan: { flexDirection: 'row', gap: 10 },
  hint: { textAlign: 'center' },
  or: { textAlign: 'center', marginTop: 8 },
});

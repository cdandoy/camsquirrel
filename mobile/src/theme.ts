import { StyleSheet } from 'react-native';

/** The colours of the web page. */
export const colors = {
  page: '#0b0f12', panel: '#12181c', raised: '#1a2227', line: '#263138',
  text: '#f1f5f9', muted: '#93a1a9', accent: '#2dd4bf', onAccent: '#042f2e', error: '#fca5a5',
};

export const shared = StyleSheet.create({
  text: { color: colors.text, fontSize: 16 },
  muted: { color: colors.muted, fontSize: 14 },
  error: { color: colors.error, fontSize: 14 },
  button: { minHeight: 48, borderRadius: 10, alignItems: 'center', justifyContent: 'center', paddingHorizontal: 16, backgroundColor: colors.accent },
  /** Beside a more important button. */
  second: { backgroundColor: colors.raised, borderWidth: 1, borderColor: colors.line },
  secondText: { color: colors.text },
  disabled: { opacity: 0.5 },
  buttonText: { color: colors.onAccent, fontSize: 16, fontWeight: '600' },
});

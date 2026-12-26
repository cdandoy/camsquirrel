import { CameraView, useCameraPermissions } from 'expo-camera';
import { useEffect, useRef, useState } from 'react';
import { BackHandler, Linking, Pressable, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { parseCode, type Code } from './api';
import { colors, shared } from './theme';

/** Reads the QR code of the web page. The system asks for the permission at the first use. */
export function Scanner({ onCode, onClose }: { onCode: (code: Code) => void; onClose: () => void }) {
  const [permission, ask] = useCameraPermissions();
  const [other, setOther] = useState(false);
  /** The camera reports the same code many times. */
  const found = useRef(false);

  useEffect(() => {
    if (permission && !permission.granted && permission.canAskAgain) ask();
  }, [permission?.granted, permission?.canAskAgain]);
  useEffect(() => {
    const back = BackHandler.addEventListener('hardwareBackPress', () => { onClose(); return true; });
    return () => back.remove();
  }, [onClose]);

  function read({ data }: { data: string }) {
    if (found.current) return;
    const code = parseCode(data);
    setOther(!code);
    if (!code) return;
    found.current = true;
    onCode(code);
  }

  const refused = permission && !permission.granted;
  return (
    <View style={styles.page}>
      {permission?.granted && (
        <CameraView style={StyleSheet.absoluteFill} facing="back" barcodeScannerSettings={{ barcodeTypes: ['qr'] }} onBarcodeScanned={read} />
      )}
      <SafeAreaView style={styles.content}>
        <Text style={[shared.text, styles.text]} accessibilityLiveRegion="polite">
          {refused ? 'CamSquirrel needs the camera to scan the code.' : other ? 'This is not a QR code of CamSquirrel.' : 'Point the camera at the QR code on the web page.'}
        </Text>
        {permission?.granted && <View style={styles.frame} />}
        <View style={styles.buttons}>
          {refused && (
            <Pressable accessibilityRole="button" style={shared.button} onPress={() => (permission.canAskAgain ? ask() : Linking.openSettings())}>
              <Text style={shared.buttonText}>{permission.canAskAgain ? 'Allow the camera' : 'Open the settings'}</Text>
            </Pressable>
          )}
          <Pressable accessibilityRole="button" style={[shared.button, shared.second]} onPress={onClose}>
            <Text style={[shared.buttonText, shared.secondText]}>Cancel</Text>
          </Pressable>
        </View>
      </SafeAreaView>
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.page },
  content: { flex: 1, alignItems: 'center', justifyContent: 'space-between', padding: 24 },
  text: { textAlign: 'center', borderRadius: 10, overflow: 'hidden', padding: 12, backgroundColor: 'rgba(11, 15, 18, 0.8)' },
  frame: { width: 240, height: 240, borderRadius: 20, borderWidth: 3, borderColor: colors.accent },
  buttons: { gap: 12, minWidth: 200 },
});

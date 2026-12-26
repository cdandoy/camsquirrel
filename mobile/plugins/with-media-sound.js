const { withMainApplication } = require('expo/config-plugins');

const START = 'loadReactNative(this)';

/** WebRTC plays sound like a phone call: with the call volume, and often on the earpiece. Here it is like the sound of a video. */
module.exports = (config) => withMainApplication(config, (main) => {
  const code = main.modResults.contents;
  if (code.includes('audioDeviceModule')) return main;
  if (!code.includes(START)) throw new Error('with-media-sound: MainApplication has changed.');
  main.modResults.contents = code.replace(START, `com.oney.WebRTCModule.WebRTCModuleOptions.getInstance().audioDeviceModule =
      org.webrtc.audio.JavaAudioDeviceModule.builder(this)
        .setEnableVolumeLogger(false)
        .setAudioAttributes(
          android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
            .build())
        .createAudioDeviceModule()
    ${START}`);
  return main;
});

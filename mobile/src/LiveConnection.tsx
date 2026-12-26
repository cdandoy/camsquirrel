import { useEffect, useRef, useState } from 'react';
import { AppState } from 'react-native';
import { MediaStream, RTCPeerConnection, type MediaStreamTrack } from 'react-native-webrtc';
import { ApiError, request } from './api';

const RETRY_MS = 3000;
const GATHERING_MS = 2000;

/** `url`: of the stream, for RTCView. */
export interface Feed {
  url?: string;
  error?: string;
}

/**
 * The WebRTC connection (WHEP) of one camera. Connects again after a failure, and stops in the background. It shows
 * nothing: the picture is a FeedView, which can move to another place of the screen without a new connection.
 */
export function LiveConnection({ server, camera, sound, onFeed, onSignedOut }: {
  server: string; camera: string; sound: boolean; onFeed: (camera: string, feed: Feed) => void; onSignedOut: () => void;
}) {
  const [attempt, setAttempt] = useState(0);
  const [active, setActive] = useState(AppState.currentState !== 'background');
  const audio = useRef<MediaStreamTrack | null>(null);
  const soundOn = useRef(sound);
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;

  useEffect(() => {
    // "inactive" is short, for example behind a system dialog of iOS.
    const s = AppState.addEventListener('change', (state) => { if (state !== 'inactive') setActive(state === 'active'); });
    return () => s.remove();
  }, []);

  // Without this, a phone plays the sound at once.
  useEffect(() => {
    soundOn.current = sound;
    if (audio.current) audio.current.enabled = sound;
  }, [sound]);

  useEffect(() => {
    if (!active) return;
    const pc = new RTCPeerConnection();
    const stream = new MediaStream();
    let closed = false;
    let retry: ReturnType<typeof setTimeout> | undefined;
    let session: string | null = null;
    const end = () => { if (session) request(server, 'DELETE', session).catch(() => {}); };
    const fail = (e?: unknown) => {
      if (closed) return;
      if (e instanceof ApiError && e.status === 401) return signedOut.current();
      onFeed(camera, { error: e instanceof Error ? e.message : undefined });
      retry ??= setTimeout(() => setAttempt((n) => n + 1), RETRY_MS);
    };

    pc.addTransceiver('video', { direction: 'recvonly' });
    pc.addTransceiver('audio', { direction: 'recvonly' });
    pc.addEventListener('track', ({ track }) => {
      if (closed || !track) return;
      if (track.kind === 'audio') {
        audio.current = track;
        track.enabled = soundOn.current;
      }
      stream.addTrack(track);
      if (track.kind === 'video') onFeed(camera, { url: stream.toURL() });
    });
    pc.addEventListener('connectionstatechange', () => {
      if (pc.connectionState === 'failed' || pc.connectionState === 'disconnected') fail();
    });

    async function connect() {
      await pc.setLocalDescription(await pc.createOffer());
      await new Promise<void>((resolve) => {
        const check = () => { if (pc.iceGatheringState === 'complete') resolve(); };
        pc.addEventListener('icegatheringstatechange', check);
        setTimeout(resolve, GATHERING_MS); // The addresses of this network come first.
        check();
      });
      if (closed) return;
      const response = await request(server, 'POST', `/api/live/${encodeURIComponent(camera)}/whep`, pc.localDescription!.sdp, 'application/sdp');
      session = response.headers.get('Location');
      if (closed) return end();
      await pc.setRemoteDescription({ type: 'answer', sdp: await response.text() });
    }
    connect().catch(fail);

    return () => {
      closed = true;
      clearTimeout(retry);
      end();
      audio.current = null;
      pc.close();
      onFeed(camera, {});
    };
  }, [server, camera, attempt, active, onFeed]);

  return null;
}

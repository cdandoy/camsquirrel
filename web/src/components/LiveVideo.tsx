import { useEffect, useRef, useState } from 'react';

const RETRY_MS = 3000;

/** Live view over WebRTC (WHEP). Connects again after a failure. */
export function LiveVideo({ camera, sound }: { camera: string; sound: boolean }) {
  const video = useRef<HTMLVideoElement>(null);
  const [connected, setConnected] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const pc = new RTCPeerConnection();
    const stream = new MediaStream();
    let closed = false;
    let retry: ReturnType<typeof setTimeout> | undefined;
    let session: string | null = null;
    const end = () => { if (session) fetch(session, { method: 'DELETE' }).catch(() => {}); };
    const fail = () => {
      if (closed) return;
      setConnected(false);
      retry ??= setTimeout(() => setAttempt((n) => n + 1), RETRY_MS);
    };

    pc.addTransceiver('video', { direction: 'recvonly' });
    pc.addTransceiver('audio', { direction: 'recvonly' });
    pc.ontrack = (e) => {
      stream.addTrack(e.track);
      if (video.current) video.current.srcObject = stream;
    };
    pc.onconnectionstatechange = () => {
      if (pc.connectionState === 'connected') setConnected(true);
      if (pc.connectionState === 'failed' || pc.connectionState === 'disconnected') fail();
    };

    async function connect() {
      await pc.setLocalDescription(await pc.createOffer());
      await new Promise<void>((resolve) => {
        const check = () => pc.iceGatheringState === 'complete' && resolve();
        pc.onicegatheringstatechange = check;
        check();
      });
      if (closed) return;
      const response = await fetch(`/api/live/${camera}/whep`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/sdp' },
        body: pc.localDescription!.sdp,
      });
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      session = response.headers.get('Location');
      if (closed) return end();
      await pc.setRemoteDescription({ type: 'answer', sdp: await response.text() });
    }
    connect().catch(fail);

    return () => {
      closed = true;
      clearTimeout(retry);
      end(); // Before close(): MediaMTX forgets a closed session.
      pc.close();
    };
  }, [camera, attempt]);

  return (
    <div className="relative h-full">
      <video ref={video} autoPlay muted={!sound} playsInline className="h-full w-full bg-black object-contain" />
      {!connected && <p className="absolute inset-0 grid place-items-center text-sm text-muted">Connecting…</p>}
    </div>
  );
}

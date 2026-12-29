import { modelName } from 'expo-device';
import * as SecureStore from 'expo-secure-store';

export interface User {
  id: number;
  name: string;
  admin: boolean;
}

export interface Camera {
  id: string;
  name: string;
  state: 'ONLINE' | 'OFFLINE' | 'LOGIN_REFUSED' | 'DISABLED';
  stream?: { width: number; height: number; audioCodec?: string | null } | null;
}

/** Width by height of the picture. */
export const pictureRatio = ({ stream }: Camera) => (stream?.width && stream.height ? stream.width / stream.height : 16 / 9);

/** Of the camera names over the pictures. An administrator chooses it on the web page. */
export type Corner = 'TOP_LEFT' | 'TOP_RIGHT' | 'BOTTOM_LEFT' | 'BOTTOM_RIGHT';

export type Thing = 'PERSON' | 'PET' | 'CAR';

export interface Photo {
  id: number;
  takenAt: number;
  /** null: not analyzed yet. */
  things?: Thing[] | null;
}

export interface MotionEvent {
  id: number;
  cameraId: string;
  startedAt: number;
  endedAt: number;
  /** false: only the photos are left. Older servers do not send it. */
  video?: boolean;
  photos: Photo[];
}

/** `waitSeconds`: after a wrong password, the server refuses the next attempt during this time. */
export class ApiError extends Error {
  constructor(message: string, readonly status?: number, readonly waitSeconds?: number | null) {
    super(message);
  }
}

const SERVER = 'server';
/** The session as `name=value`. The system also has it, but on Android the video player does not get it from there. */
const SESSION = 'session';
const LAST_LINK = 'last-link';
const TIMEOUT_MS = 10_000;

export const savedServer = () => SecureStore.getItemAsync(SERVER);
export const saveServer = (server: string) => SecureStore.setItemAsync(SERVER, server);

export const savedSession = () => SecureStore.getItemAsync(SESSION);

/** `192.168.1.10` → `http://192.168.1.10:5480` */
export function serverAddress(text: string) {
  const trimmed = text.trim();
  const m = /^(?:(https?):\/\/)?([a-z0-9.-]+|\[[0-9a-f:]+\])(?::(\d{1,5}))?\/*$/i.exec(trimmed);
  if (!m) throw new ApiError('Enter the address of the server, for example 192.168.1.10.');
  const scheme = (m[1] ?? 'http').toLowerCase();
  const port = m[3] ?? (scheme === 'http' ? '5480' : undefined);
  return `${scheme}://${m[2]}${port ? `:${port}` : ''}`;
}

/** The session is a cookie: the system keeps it, and sends it with each request to this server. */
export async function request(server: string, method: string, path: string, body?: string, contentType = 'application/json') {
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), TIMEOUT_MS);
  let response: Response;
  try {
    response = await fetch(server + path, { method, body, headers: body === undefined ? undefined : { 'Content-Type': contentType }, signal: abort.signal });
  } catch {
    throw new ApiError(`${server} does not answer. Is this device in the same network?`);
  } finally {
    clearTimeout(timer);
  }
  const session = /(?:^|,\s*)(camsquirrel\w*=([^;,]*))/.exec(response.headers.get('set-cookie') ?? '');
  if (session?.[2]) await SecureStore.setItemAsync(SESSION, session[1]);
  else if (session) await SecureStore.deleteItemAsync(SESSION);
  if (!response.ok) {
    const error = await response.json().catch(() => null);
    throw new ApiError(error?.message ?? `The server answered with an error (HTTP ${response.status}).`, response.status, error?.waitSeconds);
  }
  return response;
}

/** The person whose session this device has. */
export async function currentUser(server: string): Promise<User | null> {
  const state = await (await request(server, 'GET', '/api/auth/state')).json();
  return state.user ?? null;
}

export async function signIn(server: string, name: string, password: string): Promise<User> {
  return (await request(server, 'POST', '/api/auth/login', JSON.stringify({ name, password }))).json();
}

/** A QR code of the web page. */
export interface Code {
  server: string;
  token: string;
}

/** `claim`: the secret of this device, only after the scan. For another device of the same person, the scan signs in at once. */
export interface Join {
  claim?: string | null;
  state: 'OPEN' | 'SCANNED' | 'NAMED' | 'DONE';
  name?: string | null;
  kind: 'NEW_USER' | 'NEW_PASSWORD' | 'DEVICE';
}

/** The text of a QR code, or the link of the web page that opens this app with it. undefined: not from CamSquirrel. */
export function parseCode(text: string): Code | undefined {
  let url = text.trim();
  const link = /^camsquirrel:\/\/code\/?\?url=([^&#]+)$/.exec(url);
  try {
    if (link) url = decodeURIComponent(link[1]);
    const m = /^(https?:\/\/[^/?#@]+)\/(?:join|device)#([\w-]{43})$/.exec(url);
    return m ? { server: serverAddress(m[1]), token: m[2] } : undefined;
  } catch {
    return undefined;
  }
}

/** Android gives the last link again when the person opens the app from the recent apps. */
export async function isNewLink({ token }: Code) {
  if (await SecureStore.getItemAsync(LAST_LINK) === token) return false;
  await SecureStore.setItemAsync(LAST_LINK, token);
  return true;
}

/** The code works one time. */
export async function scanCode({ server, token }: Code): Promise<Join> {
  return (await request(server, 'POST', '/api/auth/join/scan', JSON.stringify({ token, device: modelName }))).json();
}

export async function completeJoin(server: string, claim: string, name: string | null, password: string): Promise<Join> {
  return (await request(server, 'POST', '/api/auth/join/complete', JSON.stringify({ claim, name, password }))).json();
}

/** When it is DONE, this device is signed in. */
export async function joinState(server: string, claim: string): Promise<Join> {
  return (await request(server, 'POST', '/api/auth/join/state', JSON.stringify({ claim }))).json();
}

export const signOut = (server: string) => request(server, 'POST', '/api/auth/logout');

export async function getCameras(server: string): Promise<Camera[]> {
  return (await request(server, 'GET', '/api/cameras')).json();
}

export async function getNamePosition(server: string): Promise<Corner> {
  return (await (await request(server, 'GET', '/api/settings/live')).json()).namePosition;
}

/** Newest first, of one camera or of all. The times are epoch milliseconds. */
export async function getEvents(server: string, from: number, to: number, camera?: string): Promise<MotionEvent[]> {
  return (await request(server, 'GET', `/api/events?from=${from}&to=${to}${camera ? `&camera=${camera}` : ''}`)).json();
}

/** Where a time bar of a camera has something to play. */
export interface Recorded {
  /** The end of the last recording before the period, at most its start. null: there is none. */
  previous?: number | null;
  /** The start of the first recording after the period. */
  next?: number | null;
  periods: { from: number; to: number }[];
}

export async function getRecorded(server: string, camera: string, from: number, to: number): Promise<Recorded> {
  return (await request(server, 'GET', `/api/cameras/${camera}/recorded?from=${from}&to=${to}`)).json();
}

export interface Segment {
  startedAt: number;
  durationMs: number;
}

/** The recorded files of this time, oldest first. */
export async function getSegments(server: string, camera: string, from: number, to: number): Promise<Segment[]> {
  return (await request(server, 'GET', `/api/cameras/${camera}/segments?from=${from}&to=${to}`)).json();
}

/** AAC: after a jump, the FLAC decoder of Android reports errors for all the sound that follows. */
export async function playlist(server: string, camera: string, from: number, to: number) {
  const session = await savedSession();
  return { uri: `${server}/api/cameras/${camera}/playlist.m3u8?from=${from}&to=${to}&aac=true`, contentType: 'hls' as const, headers: session ? { Cookie: session } : undefined };
}

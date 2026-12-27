export type CameraState = 'ONLINE' | 'OFFLINE' | 'LOGIN_REFUSED' | 'DISABLED';

export type Sensitivity = 'OFF' | 'LOW' | 'MEDIUM' | 'HIGH';
export type RecordMode = 'ALL' | 'MOTION';

export interface Stream {
  videoCodec?: string | null;
  width: number;
  height: number;
  audioCodec?: string | null;
  kbps: number;
}

export interface Camera {
  id: string;
  name: string;
  host: string;
  port: number;
  path: string;
  username?: string | null;
  hasPassword: boolean;
  enabled: boolean;
  /** From the configuration file: cannot be edited. */
  state: CameraState;
  /** With LOGIN_REFUSED: the time of the next attempt. */
  loginRetryAt?: number | null;
  stream?: Stream | null;
  /** The stream for the motion detection. Without it, the detection uses the recorded stream. */
  motionPath?: string | null;
  sensitivity: Sensitivity;
  recordMode: RecordMode;
  recordSound: boolean;
  /** false: only the live view and the motion detection. */
  record: boolean;
  /** The motion detection receives pictures now. */
  motionWatching: boolean;
  moving: boolean;
}

export interface CameraInput {
  name: string;
  host: string;
  port: number;
  path: string;
  username: string | null;
  /** null keeps the stored password. */
  password: string | null;
  enabled: boolean;
  motionPath: string | null;
  sensitivity: Sensitivity;
  recordMode: RecordMode;
  recordSound: boolean;
  /** false: only the live view and the motion detection. */
  record: boolean;
}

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
  /** At least a part of it can be played. Otherwise only the photos are left. */
  video: boolean;
  /** One each 10 s, and one when something new is recognized. The first ones come some seconds after the start. */
  photos: Photo[];
}

export interface SystemInfo {
  cpuPercent: number;
  memoryUsed: number;
  memoryTotal: number;
  dataDir: string;
  diskFree: number;
  diskTotal: number;
  recordingBytes: number;
  remote?: { enabled: boolean; lock: boolean; bucket: string; endpoint?: string | null; recordingBytes: number; pendingBytes: number } | null;
}

export type Corner = 'TOP_LEFT' | 'TOP_RIGHT' | 'BOTTOM_LEFT' | 'BOTTOM_RIGHT';

export interface LiveSettings {
  /** Of the camera names in the live view. */
  namePosition: Corner;
}

export interface RecognitionSettings {
  /** 0: only the photos. */
  intervalSeconds: number;
}

export interface RemoteStorageInput {
  enabled: boolean;
  /** Empty: AWS. */
  endpoint: string;
  region: string;
  bucket: string;
  prefix: string;
  accessKey: string;
  /** Empty: the stored one. */
  secretKey: string;
  /** null: with the keys. */
  profile: string | null;
  pathStyle: boolean;
  /** S3 Object Lock. */
  lock: boolean;
}

export interface RemoteStorage {
  enabled: boolean;
  endpoint?: string | null;
  region: string;
  bucket: string;
  prefix: string;
  accessKey?: string | null;
  hasSecretKey: boolean;
  profile?: string | null;
  /** In the AWS files of the server. */
  profiles: string[];
  pathStyle: boolean;
  lock: boolean;
  /** Numbers of recordings: on S3, on S3 without a local copy, and waiting for their upload. */
  stored: number;
  onlyRemote: number;
  waiting: number;
  /** Recordings that wait until the recognition has looked for a person. */
  undecided: number;
  photos: number;
  photosWaiting: number;
  /** Of the last upload. */
  error?: string | null;
}

/** What goes to the remote storage. */
export interface UploadRules {
  /** false: only photos. */
  video: boolean;
  /** With the video, also all photos. */
  photos: boolean;
  /** Without the video: at most one photo of each camera in this time. */
  photoSeconds: number;
  onlyPeople: boolean;
  /** Then everything is uploaded, also with onlyPeople. */
  recognitionOff: boolean;
  recognitionError?: string | null;
}

export interface Retention {
  /** How long a camera that keeps only motion also keeps the rest, on the local disk. */
  fullHours: number;
  localDays: number;
  remoteDays: number;
}

export interface Me {
  id: number;
  name: string;
  admin: boolean;
}

export interface Permissions {
  admin: boolean;
  allCameras: boolean;
  /** Only without admin and allCameras. */
  cameras: string[];
}

export interface User extends Me, Permissions {
  /** After too many wrong passwords. */
  locked: boolean;
}

/** OPEN: not scanned. SCANNED: the new device shows its form. NAMED: the form is sent, the permissions are missing. */
export type JoinStep = 'OPEN' | 'SCANNED' | 'NAMED' | 'DONE';

export interface Invite {
  id: string;
  token: string;
  /** Of the server, in the network. */
  address?: string | null;
}

export interface InviteProgress {
  state: JoinStep;
  name?: string | null;
  /** The administrator has saved the permissions. */
  permitted: boolean;
}

export interface Join {
  /** Only after the scan. */
  claim?: string | null;
  state: JoinStep;
  name?: string | null;
  kind: 'NEW_USER' | 'NEW_PASSWORD' | 'DEVICE';
}

/** The event of the window when the server does not know the session any more. */
export const SIGNED_OUT = 'camsquirrel-signed-out';

/** `waitSeconds`: after a wrong password, the server refuses the next attempt during this time. */
export class ApiError extends Error {
  constructor(message: string, readonly waitSeconds?: number | null) {
    super(message);
  }
}

/** Asks for the password. false: the person cancelled. */
let askPassword: (() => Promise<boolean>) | undefined;
let asking: Promise<boolean> | undefined;
export const setAskPassword = (ask: typeof askPassword) => { askPassword = ask; };

/** Several refused requests share one question. */
function unlocked() {
  asking ??= askPassword?.().finally(() => { asking = undefined; });
  return asking ?? Promise.resolve(false);
}

async function call<T>(method: string, url: string, body?: unknown): Promise<T> {
  let response: Response;
  try {
    response = await fetch(url, {
      method,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new Error('The CamSquirrel server does not answer.');
  }
  if (response.status === 401) window.dispatchEvent(new Event(SIGNED_OUT));
  if (!response.ok) {
    const error = await response.json().catch(() => null);
    if (error?.locked) {
      if (await unlocked()) return call(method, url, body);
      throw new ApiError('Not done: this needs your password.');
    }
    throw new ApiError(error?.message ?? `The server answered with an error (HTTP ${response.status}).`, error?.waitSeconds);
  }
  const text = await response.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

/** `found`: files of the store. `recordings`, `photos` and `cameras`: what was not known here. */
export interface RestoreState {
  running: boolean;
  done: boolean;
  found: number;
  recordings: number;
  photos: number;
  cameras: number;
  error?: string | null;
}

export interface Recovery {
  /** The user has copied the present code. */
  saved: boolean;
  restore: RestoreState;
}

export interface DailyVolume {
  /** 2026-12-24, in the time zone of this browser. */
  day: string;
  cameraId: string;
  bytes: number;
  /** On S3, with the photos. */
  recordings: number;
}

/** Of the last 30 days. A day without recordings is missing. */
export const getDailyVolumes = (store: 'LOCAL' | 'REMOTE') => call<DailyVolume[]>('GET', `/api/system/daily-volumes/${store}?zone=${encodeURIComponent(Intl.DateTimeFormat().resolvedOptions().timeZone)}`);
export const getRecovery = () => call<Recovery>('GET', '/api/recovery');
export const getRecoveryCodes = () => call<{ codes: string[] }>('POST', '/api/recovery/code');
export const confirmRecoveryCode = () => call<Recovery>('POST', '/api/recovery/saved');
export const restoreRecordings = (code: string) => call<Recovery>('POST', '/api/recovery/restore', { code });
/** The times of a playback have fractions, which the server refuses. */
const period = (from: number, to: number) => `from=${Math.round(from)}&to=${Math.round(to)}`;
export const MAX_VIDEO_MS = 10 * 60_000;
/** A file for any player. At most 10 minutes: the server ignores the rest. */
export const videoUrl = (camera: string, from: number, to: number) => `/api/cameras/${camera}/video.mp4?${period(from, to)}`;

export const getAuthState = () => call<{ setup: boolean; setupCode: boolean; user?: Me | null; unlockedSeconds: number }>('GET', '/api/auth/state');
/** For the changes of an administrator, during 60 minutes. */
export const unlock = (password: string) => call<void>('POST', '/api/auth/unlock', { password });
export const lock = () => call<void>('POST', '/api/auth/lock');
/** The server writes a code to a file of its data folder. */
export const requestCode = () => call<void>('POST', '/api/auth/code');
export const createFirstUser = (name: string, password: string, code: string | null) => call<Me>('POST', '/api/auth/setup', { name, password, code });
export const login = (name: string, password: string) => call<Me>('POST', '/api/auth/login', { name, password });
export const resetPassword = (name: string, password: string, code: string) => call<Me>('POST', '/api/auth/reset', { name, password, code });
export const logout = () => call<void>('POST', '/api/auth/logout');
export const logoutOthers = () => call<void>('POST', '/api/auth/logout-others');
export const changePassword = (current: string, password: string) => call<void>('PUT', '/api/auth/password', { current, password });
export const scanJoin = (token: string) => call<Join>('POST', '/api/auth/join/scan', { token });
export const completeJoin = (claim: string, name: string | null, password: string) => call<Join>('POST', '/api/auth/join/complete', { claim, name, password });
export const joinState = (claim: string) => call<Join>('POST', '/api/auth/join/state', { claim });

/** For the mobile app of the same person. The server first wants the password, see `unlock`. */
export const createDeviceCode = () => call<Invite>('POST', '/api/devices/codes');
/** `device`: the name of the device that is now signed in. */
export const getDeviceCode = (id: string) => call<{ device?: string | null }>('GET', `/api/devices/codes/${id}`);
export const cancelDeviceCode = (id: string) => call<void>('DELETE', `/api/devices/codes/${id}`);

export const getUsers = () => call<User[]>('GET', '/api/users');
export const addUser = (name: string, password: string, permissions: Permissions) => call<User>('POST', '/api/users', { name, password, permissions });
export const setUserPermissions = (id: number, permissions: Permissions) => call<void>('PUT', `/api/users/${id}/permissions`, permissions);
export const unlockUser = (id: number) => call<void>('POST', `/api/users/${id}/unlock`);
export const removeUser = (id: number) => call<void>('DELETE', `/api/users/${id}`);
/** With a user: a new password for this user. Without: a new user. */
export const createInvite = (userId: number | null) => call<Invite>('POST', '/api/invites', { userId });
export const getInvite = (id: string) => call<InviteProgress>('GET', `/api/invites/${id}`);
export const permitInvite = (id: string, permissions: Permissions) => call<InviteProgress>('PUT', `/api/invites/${id}/permissions`, permissions);
export const cancelInvite = (id: string) => call<void>('DELETE', `/api/invites/${id}`);

export const getCameras = () => call<Camera[]>('GET', '/api/cameras');
export const addCamera = (input: CameraInput) => call<Camera>('POST', '/api/cameras', input);
/** Saves nothing. `id`: the edited camera, to use its stored password if there is no new one. */
export const testCamera = (camera: CameraInput, id?: string) => call<{ works: boolean; message: string }>('POST', '/api/cameras/test', { id, camera });
export const editCamera = (id: string, input: CameraInput) => call<Camera>('PUT', `/api/cameras/${id}`, input);
/** Changes only the switch: the server keeps the password. */
/** Changes only the given switches. */
export const switchCamera = (id: string, change: Partial<Pick<Camera, 'enabled' | 'record' | 'recordSound'>>) => call<Camera>('PATCH', `/api/cameras/${id}`, change);
export const removeCamera = (id: string) => call<void>('DELETE', `/api/cameras/${id}`);
/** 0 to 1, from the left and from the top of the picture. */
export interface Point {
  x: number;
  y: number;
}

/** A polygon in the picture where motion counts. */
export interface Zone {
  points: Point[];
}

/** None: motion counts in the whole picture. */
export const getZones = (id: string) => call<Zone[]>('GET', `/api/cameras/${id}/zones`);
export const setZones = (id: string, zones: Zone[]) => call<void>('PUT', `/api/cameras/${id}/zones`, zones);
/** All cameras, in their new order. */
export const orderCameras = (ids: string[]) => call<void>('POST', '/api/cameras/order', ids);
export const retryLogin = (id: string) => call<void>('POST', `/api/cameras/${id}/retry`);
export const getSystem = () => call<SystemInfo>('GET', '/api/system');
export const getRetention = () => call<Retention>('GET', '/api/settings/retention');
export const setRetention = (retention: Retention) => call<Retention>('PUT', '/api/settings/retention', retention);
export const getLiveSettings = () => call<LiveSettings>('GET', '/api/settings/live');
export const setLiveSettings = (settings: LiveSettings) => call<LiveSettings>('PUT', '/api/settings/live', settings);
export const getRecognition = () => call<RecognitionSettings>('GET', '/api/settings/recognition');
export const setRecognition = (settings: RecognitionSettings) => call<RecognitionSettings>('PUT', '/api/settings/recognition', settings);
export const getRemoteStorage = () => call<RemoteStorage>('GET', '/api/settings/remote');
/** Tests the store first, if it is enabled. */
export const setRemoteStorage = (input: RemoteStorageInput) => call<RemoteStorage>('PUT', '/api/settings/remote', input);
export const getUploadRules = () => call<UploadRules>('GET', '/api/settings/uploads');
export const setUploadRules = ({ video, photos, photoSeconds, onlyPeople }: UploadRules) =>
  call<UploadRules>('PUT', '/api/settings/uploads', { video, photos, photoSeconds, onlyPeople });
/** Newest first, at most 1000. Without a camera: of all cameras. */
export const getEvents = (from: number, to: number, camera?: string) =>
  call<MotionEvent[]>('GET', `/api/events?${period(from, to)}${camera ? `&camera=${camera}` : ''}`);
export const photoUrl = (photo: Photo) => `/api/photos/${photo.id}.jpg`;
/** Where a time bar of a camera has something to play. Epoch milliseconds. */
export interface Recorded {
  /** The end of the last recording before the period, at most its start. null: there is none. */
  previous?: number | null;
  /** The start of the first recording after the period. */
  next?: number | null;
  periods: { from: number; to: number }[];
}

export const getRecorded = (camera: string, from: number, to: number) =>
  call<Recorded>('GET', `/api/cameras/${camera}/recorded?${period(from, to)}`);
export const playlistUrl = (camera: string, from: number, to: number) =>
  `/api/cameras/${camera}/playlist.m3u8?${period(from, to)}`;

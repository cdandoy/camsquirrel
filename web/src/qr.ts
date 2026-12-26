import type { Invite } from './api';

const isLocal = ['127.0.0.1', 'localhost', '[::1]'].includes(location.hostname);

/** There is no app for the iPhone yet. */
export const hasApp = /android/i.test(navigator.userAgent);

/**
 * `join`: a new user or a new password. `device`: another device of the same person.
 * 127.0.0.1 on a phone is the phone itself, so the code has the address of the server in the network.
 */
export function codeUrl(page: 'join' | 'device', invite: Invite) {
  const host = isLocal && invite.address ? `${invite.address}${location.port && `:${location.port}`}` : location.host;
  return `${location.protocol}//${host}/${page}#${invite.token}`;
}

/** Opens the mobile app with the address of a QR code. */
export const appUrl = (url: string) => `camsquirrel://code?url=${encodeURIComponent(url)}`;

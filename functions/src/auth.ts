import { HttpsError, type CallableRequest } from 'firebase-functions/v2/https';

type Auth = CallableRequest['auth'];

/** Every function that touches household data starts with one of these. */
export function requireUser(auth: Auth): string {
  if (!auth) throw new HttpsError('unauthenticated', 'Sign in first.');
  return auth.uid;
}

export function requireVerifiedUser(auth: Auth): string {
  const uid = requireUser(auth);
  if (auth!.token.email_verified !== true) {
    throw new HttpsError('failed-precondition', 'Verify your email address first.');
  }
  return uid;
}

/** For actions that can't be undone: the password must have been entered just now. */
export function requireRecentSignIn(auth: Auth, maxAgeSeconds = 300, now = Date.now()): string {
  const uid = requireUser(auth);
  if (now / 1000 - auth!.token.auth_time > maxAgeSeconds) {
    throw new HttpsError('failed-precondition', 'Sign in again first.');
  }
  return uid;
}

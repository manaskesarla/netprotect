import { HttpsError } from 'firebase-functions/v2/https';

/** Every function that touches household data starts with this. */
export function requireUser(auth: { uid: string } | undefined): string {
  if (!auth) throw new HttpsError('unauthenticated', 'Sign in first.');
  return auth.uid;
}

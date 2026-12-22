import { onCall } from 'firebase-functions/v2/https';
import { requireUser } from './auth.js';

/** Proves that the app can reach the server. Returns nothing about any household. */
export const ping = onCall((request) => {
  requireUser(request.auth);
  return { ok: true };
});

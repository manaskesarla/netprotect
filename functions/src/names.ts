import { HttpsError } from 'firebase-functions/v2/https';

export const MAX_NAME_LENGTH = 40; // Also enforced by firebase/firestore.rules.

export function householdName(value: unknown): string {
  const name = typeof value === 'string' ? value.trim() : '';
  if (name.length === 0 || name.length > MAX_NAME_LENGTH) {
    throw new HttpsError('invalid-argument', `Use a name of 1 to ${MAX_NAME_LENGTH} characters.`);
  }
  return name;
}

export function deviceName(value: unknown): string {
  const name = typeof value === 'string' ? value.trim() : '';
  if (name.length === 0 || name.length > MAX_NAME_LENGTH) {
    throw new HttpsError('invalid-argument', `Give the phone a name of 1 to ${MAX_NAME_LENGTH} characters.`);
  }
  return name;
}

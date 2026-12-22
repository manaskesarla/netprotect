import { createHash, randomBytes, randomInt } from 'node:crypto';

/** No 0, O, 1, I: they are easy to confuse when typing. */
export const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
export const CODE_LENGTH = 8;

export const newSecret = () => randomBytes(32).toString('base64url');

export const newTypedCode = () =>
  Array.from({ length: CODE_LENGTH }, () => CODE_ALPHABET[randomInt(CODE_ALPHABET.length)]).join('');

/** Accepts what people actually type: lower case, spaces and dashes. */
export const tidyTypedCode = (value: string) => value.replace(/[\s-]/g, '').toUpperCase();

export const hash = (value: string) => createHash('sha256').update(value).digest('hex');

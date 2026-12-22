import { describe, expect, it } from 'vitest';
import { CODE_ALPHABET, newSecret, newTypedCode, tidyTypedCode } from '../src/codes.js';

describe('pairing codes', () => {
  it('leave out characters that are easy to confuse', () => {
    expect(CODE_ALPHABET).not.toMatch(/[0O1I]/);
    expect(newTypedCode()).toMatch(/^[A-HJ-NP-Z2-9]{8}$/);
  });

  it('use a long secret that is different every time', () => {
    expect(newSecret()).toHaveLength(43);
    expect(newSecret()).not.toBe(newSecret());
  });

  it('forgive spaces, dashes and lower case', () => {
    expect(tidyTypedCode(' abcd-efgh ')).toBe('ABCDEFGH');
  });
});

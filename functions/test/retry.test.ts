import { describe, expect, it, vi } from 'vitest';
import { withRetry } from '../src/retry.js';

describe('withRetry', () => {
  it('returns once the job works', async () => {
    const job = vi.fn().mockRejectedValueOnce(new Error('busy')).mockResolvedValue('done');
    await expect(withRetry(job, 3, 0)).resolves.toBe('done');
    expect(job).toHaveBeenCalledTimes(2);
  });

  it('gives up after the last attempt', async () => {
    const job = vi.fn().mockRejectedValue(new Error('down'));
    await expect(withRetry(job, 3, 0)).rejects.toThrow('down');
    expect(job).toHaveBeenCalledTimes(3);
  });
});

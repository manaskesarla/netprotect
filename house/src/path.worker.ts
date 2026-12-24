/** Finding routes, and above all a better layout, is done away from the screen's thread. */
import { run, type Job } from './pathJob';

self.onmessage = ({ data }: MessageEvent<Job>) => (self as unknown as { postMessage(message: unknown): void }).postMessage(run(data));

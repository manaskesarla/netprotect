/**
 * Asks the worker for coverage. While it is busy only the newest request is kept, so dragging
 * never builds up a queue of old calculations.
 */
import CoverageWorker from './coverage.worker?worker&inline';
import { CoverageCalculator, type Coverage } from './coverage';
import type { Request } from './coverage.worker';

export class CoverageRunner {
  private worker: Worker | null = null;
  private readonly fallback = new CoverageCalculator();
  private busy = false;
  private next: Request | null = null;
  private current: Request | null = null;
  private id = 0;

  constructor(private readonly done: (coverage: Coverage) => void) {
    try {
      this.worker = new CoverageWorker();
      this.worker.onmessage = ({ data }) => {
        this.busy = false;
        if (this.next) this.send();
        else if (data.id === this.id) this.done(data.coverage);
      };
      this.worker.onerror = () => {
        // Calculate on the main thread instead, starting with what the worker was doing.
        this.worker = null;
        this.busy = false;
        this.next ??= this.current;
        this.send();
      };
    } catch {
      this.worker = null;
    }
  }

  ask(request: Omit<Request, 'id'>) {
    this.next = { ...request, id: ++this.id };
    if (!this.busy) this.send();
  }

  private send() {
    const request = this.next;
    if (!request) return;
    this.next = null;
    this.current = request;
    if (this.worker) {
      this.busy = true;
      this.worker.postMessage(request);
    } else {
      this.done(this.fallback.update(request.plan, request.placements, request.doorsOpen));
    }
  }
}

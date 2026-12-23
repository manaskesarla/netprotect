/** Undo and redo. Every finished action is one step. */
export class History<T> {
  private past: T[] = [];
  private future: T[] = [];

  constructor(public current: T, private readonly limit = 100) {}

  /** Records a finished change. Nothing happens if nothing changed. */
  push(next: T) {
    if (JSON.stringify(next) === JSON.stringify(this.current)) return false;
    this.past.push(this.current);
    if (this.past.length > this.limit) this.past.shift();
    this.future = [];
    this.current = next;
    return true;
  }

  undo() {
    const previous = this.past.pop();
    if (previous === undefined) return false;
    this.future.push(this.current);
    this.current = previous;
    return true;
  }

  redo() {
    const next = this.future.pop();
    if (next === undefined) return false;
    this.past.push(this.current);
    this.current = next;
    return true;
  }

  get canUndo() {
    return this.past.length > 0;
  }
  get canRedo() {
    return this.future.length > 0;
  }

  /** Starts over, as when another house is opened. */
  reset(value: T) {
    this.past = [];
    this.future = [];
    this.current = value;
  }
}

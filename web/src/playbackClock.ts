/** The start waits this long for the videos of all cameras. */
const MAX_WAIT_MS = 4000;

let count = 0;

/** The time that all cameras play together. It runs like a normal clock, and the videos follow it. */
export class PlaybackClock {
  /** Different for each clock. */
  readonly id = ++count;
  private base: number;
  /** The performance time at which `base` was true. null: the clock stands still. */
  private since: number | null = null;
  private waiting: Set<string>;
  private readonly deadline = performance.now() + MAX_WAIT_MS;
  private paused = false;

  constructor(start: number, cameras: string[]) {
    this.base = start;
    this.waiting = new Set(cameras);
  }

  time() {
    if (this.since === null && !this.paused && (this.waiting.size === 0 || performance.now() > this.deadline)) this.since = performance.now();
    return this.since === null ? this.base : this.base + performance.now() - this.since;
  }

  get running() {
    this.time();
    return this.since !== null;
  }

  /** The camera can show its picture, or has none. */
  ready(camera: string) {
    this.waiting.delete(camera);
  }

  setPaused(paused: boolean) {
    this.moveTo(this.time());
    this.paused = paused;
  }

  moveTo(time: number) {
    this.base = time;
    this.since = null;
  }
}

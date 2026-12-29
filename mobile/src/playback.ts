import type { VideoPlayer } from 'expo-video';
import { getSegments, playlist, type Segment } from './api';
import { loadRecorded, PENDING_MS, playableAt, type Known } from './recorded';

/** The player gets the recordings of this time before and after the wanted one. */
const HALF_MS = 30 * 60_000;
const TICK_MS = 250;
/** After a failure. */
const RETRY_MS = 3000;
/** The player is at the wanted position. During a drag, a picture next to it is enough, and comes faster. */
const EXACT_S = 0.3;
const DRAG_S = 2;
/** Between two seeks of a drag. */
const DRAG_SEEK_MS = 150;
/** A seek to the same position again, if the player has ignored the first one: iOS does that when it is not ready. */
const SEEK_AGAIN_MS = 1000;
const MAX_SEEKS = 3;

/** The newest time that can play. A segment lasts 10 s, and the server knows it when it is complete. */
export const latestPlayable = () => Date.now() - 25_000;

/** `to`: this window has nothing to say about a later time. */
interface Loaded { camera: string; known: Known; to: number; segments: Segment[] }

/** `active`: false for live. `camera`: of the picture in the player, which can still be the previous one. */
export interface PlaybackState {
  active: boolean;
  paused: boolean;
  loading: boolean;
  camera?: string;
  problem?: string;
}
export const LIVE: PlaybackState = { active: false, paused: false, loading: false };

/** The position in the video of a time, in ms. The player does not know about the holes between the files. */
export const positionOf = (segments: Segment[], time: number) =>
  segments.reduce((sum, s) => sum + Math.min(s.durationMs, Math.max(0, time - s.startedAt)), 0);

/** The time at a position of the video, in whole milliseconds: the server refuses others. After the end: the end. */
export function timeOf(segments: Segment[], position: number) {
  let start = 0;
  for (const s of segments) {
    if (position < start + s.durationMs) return Math.round(s.startedAt + Math.max(0, position - start));
    start += s.durationMs;
  }
  const last = segments[segments.length - 1];
  return last.startedAt + last.durationMs;
}

/** Plays the recordings of one camera after the other, from any time. It skips the holes, and goes live at the end. */
export class Playback {
  /** Where the player must go. undefined: it is there. */
  private wanted?: number;
  /** The user went back: out of a hole, it goes further back. */
  private back = false;
  private loaded?: Loaded;
  private loading = false;
  private retryAt = 0;
  private seek = { position: -1, at: 0, count: 0 };
  private ended = false;
  private paused = false;
  private dragging = false;
  private active = false;
  private problem?: string;
  private disposed = false;
  private state = LIVE;
  private timer?: ReturnType<typeof setInterval>;

  constructor(private player: VideoPlayer, private server: string, private camera: string, private onChange: (state: PlaybackState) => void) {}

  /** undefined: live. */
  time(): number | undefined {
    if (!this.active) return undefined;
    return this.wanted ?? (this.loaded?.segments.length ? timeOf(this.loaded.segments, this.player.currentTime * 1000) : undefined);
  }

  /** Plays this time, or what is next to it if there is no recording. `back`: a step back. */
  play(time: number, back = false) {
    this.goTo(time);
    this.back = back;
    this.step();
  }
  /** During a drag: only the picture of this time. */
  preview(time: number) {
    this.goTo(Math.min(time, latestPlayable() - TICK_MS));
    this.step();
  }
  private goTo(time: number) {
    this.wanted = Math.round(time);
    this.back = false;
    this.retryAt = 0;
    this.seek.position = -1;
    this.active = true;
    this.timer ??= setInterval(() => this.step(), TICK_MS);
  }

  live() {
    this.active = this.paused = false;
    this.wanted = this.problem = undefined;
    clearInterval(this.timer);
    this.timer = undefined;
    this.player.pause();
    this.publish();
  }
  setPaused(paused: boolean) {
    this.paused = paused;
    this.goOn();
  }
  /** The recording stands still during a drag, and goes on at its end. */
  setDragging(dragging: boolean) {
    this.dragging = dragging;
    this.player.seekTolerance = dragging ? { toleranceBefore: DRAG_S, toleranceAfter: DRAG_S } : {};
    this.goOn();
  }
  /** The same time of another camera. */
  setCamera(camera: string) {
    if (camera === this.camera) return;
    this.wanted = this.time();
    this.back = false;
    this.camera = camera;
    this.step();
  }
  /** The system has stopped the player in the background. */
  goOn() {
    if (!this.active) return;
    if (this.paused || this.dragging) this.player.pause();
    else if (this.wanted === undefined && !this.ended) this.player.play();
    this.step();
  }
  playerEnded() {
    this.ended = true;
    this.step();
  }
  playerFailed() {
    if (!this.active || this.loading) return;
    this.wanted ??= this.time();
    this.fail('This recording cannot be played.');
    this.publish();
  }
  /** The player is already gone at this moment. */
  dispose() {
    this.disposed = true;
    clearInterval(this.timer);
  }

  /** The next step to the wanted time. The timer and the events of the player call it. */
  step() {
    if (this.disposed || !this.active) return;
    if (!this.loading && Date.now() >= this.retryAt) this.approach();
    this.publish();
  }
  private approach() {
    const l = this.loaded;
    if (this.wanted === undefined) {
      if (!this.ended || this.paused || this.dragging || !l?.segments.length) return;
      this.wanted = timeOf(l.segments, Infinity);
    }
    if (!this.dragging && this.wanted >= latestPlayable()) return this.live();
    if (!l || !this.covers(l, this.wanted)) return void this.load(this.wanted);
    const time = playableAt(l.known, this.wanted, this.back);
    if (time === null) {
      if (!this.dragging) this.live();
      return;
    }
    this.wanted = time;
    if (!this.covers(l, time)) return void this.load(time);

    const { player, seek } = this;
    if (player.status === 'loading') return;
    if (player.status === 'error') return this.playerFailed();
    const position = positionOf(l.segments, time), now = Date.now();
    if (Math.abs(player.currentTime - position / 1000) <= (this.dragging ? DRAG_S : EXACT_S) || (position === seek.position && seek.count >= MAX_SEEKS)) {
      this.wanted = undefined;
      this.back = false;
      if (!this.paused && !this.dragging) player.play();
    } else if (now - seek.at >= (position === seek.position ? SEEK_AGAIN_MS : DRAG_SEEK_MS)) {
      this.seek = { position, at: now, count: position === seek.position ? seek.count + 1 : 1 };
      this.ended = false;
      player.currentTime = position / 1000;
    }
  }
  private covers(l: Loaded, time: number) {
    return l.camera === this.camera && time >= l.known.from && time < l.to;
  }

  private async load(time: number) {
    const { camera, server, player } = this;
    this.loading = true;
    player.pause();
    try {
      // Not the future: the playlist would then stay open.
      const from = time - HALF_MS, to = Math.min(time + HALF_MS, Date.now() - 1000);
      const [known, segments] = await Promise.all([loadRecorded(server, camera, from, to), getSegments(server, camera, from, to)]);
      const source = segments.length ? await playlist(server, camera, from, to) : undefined;
      if (this.disposed) return;
      if (source) await player.replaceAsync(source);
      if (this.disposed) return;
      // The newest files can still be missing.
      const complete = known.at - PENDING_MS;
      this.loaded = { camera, known, segments, to: to < complete ? to : Math.max(complete, segments.length ? timeOf(segments, Infinity) : 0) };
      this.seek = { position: -1, at: 0, count: 0 };
      this.ended = false;
      this.problem = undefined;
    } catch (e) {
      if (this.disposed) return;
      this.fail(e instanceof Error ? e.message : String(e));
    } finally {
      this.loading = false;
    }
    this.step();
  }
  private fail(problem: string) {
    this.loaded = undefined;
    this.problem = problem;
    this.retryAt = Date.now() + RETRY_MS;
  }

  private publish() {
    const next: PlaybackState = !this.active ? LIVE
      : { active: true, paused: this.paused, loading: this.loading && !this.dragging, camera: this.loaded?.camera, problem: this.problem };
    if ((Object.keys({ ...next, ...this.state }) as (keyof PlaybackState)[]).every((k) => next[k] === this.state[k])) return;
    this.state = next;
    this.onChange(next);
  }
}

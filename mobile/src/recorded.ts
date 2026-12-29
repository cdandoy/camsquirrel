import { getRecorded, type Recorded } from './api';

/** Two segments that follow each other can have a small hole between them. */
const HOLE_MS = 1500;
/** A step back into a hole goes to the end of the recording before it, and plays this much of it. */
const TAIL_MS = 10_000;
/** A segment takes 10 s, and is known a moment later. Nobody can say yet that there is a hole after this time. */
export const PENDING_MS = 20_000;

/** The recorded periods, and when the server told them. */
export interface Known extends Recorded {
  from: number;
  to: number;
  at: number;
}

export async function loadRecorded(server: string, camera: string, from: number, to: number): Promise<Known> {
  const at = Date.now();
  return { ...await getRecorded(server, camera, from, to), from, to, at };
}

/** The time to play in place of `time`: the same, or outside of a hole. null: there is no later recording. As on the web page. */
export function playableAt(known: Known, time: number, back = false): number | null {
  const later = known.periods.find((p) => time < p.to);
  if (later && time >= later.from - HOLE_MS) return time;
  if (back) {
    const before = known.periods.findLast((p) => p.to <= time);
    if (before) return Math.max(before.from, before.to - TAIL_MS);
    if (known.previous != null) return known.previous - TAIL_MS;
  }
  return later?.from ?? known.next ?? (time > known.at - PENDING_MS ? time : null);
}

import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';

/** Only Chrome and Edge, and only on this computer or with HTTPS: gives the page the Escape key of the full screen. */
const keyboard = (navigator as { keyboard?: { lock?: (keys: string[]) => Promise<void>; unlock: () => void } }).keyboard;

/** Shows one element on the whole screen, without the rest of the page. `size`: of the `area` in it, for the pictures. */
export function useFullScreen<T extends HTMLElement>() {
  const element = useRef<T>(null);
  const area = useRef<HTMLDivElement>(null);
  const [on, setOn] = useState(false);
  const [size, setSize] = useState({ width: window.innerWidth, height: window.innerHeight });
  /** An iPhone has no full screen for a page: the element then only covers the page, and needs a button to end this. */
  const native = !!document.documentElement.requestFullscreen;
  /** The browser has ended its full screen, but the element still covers the page: see `onEscape`. */
  const [covers, setCovers] = useState(false);
  /** What Escape does in place of the end of the full screen. */
  const escape = useRef<() => void>(undefined);
  /** The page gets the Escape key also on the full screen. */
  const locked = useRef(false);
  /** Escape is down, and the page has used it. */
  const pressed = useRef(false);
  /** By the page, and not by the user with Escape. */
  const exiting = useRef(false);

  useEffect(() => {
    const change = () => {
      const now = !!element.current && document.fullscreenElement === element.current;
      const first = now || exiting.current ? undefined : escape.current;
      exiting.current = false;
      setCovers(!!first);
      setOn(now || !!first);
      first?.();
    };
    if (native) document.addEventListener('fullscreenchange', change);
    return () => document.removeEventListener('fullscreenchange', change);
  }, [native]);

  useEffect(() => {
    if (!on) return;
    const key = (e: KeyboardEvent) => {
      if (e.key !== 'Escape' || e.repeat) return;
      if (document.fullscreenElement && !locked.current) return; // The browser ends the full screen.
      if (escape.current) {
        pressed.current = true;
        escape.current();
      } else if (!document.fullscreenElement) setOn(false);
    };
    // Not before the key is up: the browser would end the full screen with a key that is held down.
    const up = (e: KeyboardEvent) => {
      if (e.key !== 'Escape') return;
      pressed.current = false;
      if (!escape.current) unlock();
    };
    window.addEventListener('keydown', key);
    window.addEventListener('keyup', up);
    return () => {
      window.removeEventListener('keydown', key);
      window.removeEventListener('keyup', up);
      unlock();
    };
  }, [on]);

  function unlock() {
    if (locked.current) keyboard?.unlock();
    locked.current = false;
  }
  /**
   * Escape calls this first, and ends the full screen only the next time. undefined: Escape ends the full screen.
   * If the browser does not give the key to the page, its full screen ends, but the element still covers the page.
   */
  const onEscape = useCallback((action: (() => void) | undefined) => {
    escape.current = action;
    if (!action && !pressed.current) unlock();
    if (action && document.fullscreenElement) keyboard?.lock?.(['Escape']).then(() => { locked.current = true; if (!escape.current) unlock(); }, () => {});
  }, []);

  useLayoutEffect(() => {
    const a = area.current;
    if (!on || !a) return;
    const measure = () => setSize({ width: a.clientWidth, height: a.clientHeight });
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(a);
    return () => observer.disconnect();
  }, [on]);

  const enter = () => { if (native) element.current?.requestFullscreen().catch(() => {}); else setOn(true); };
  const exit = () => {
    if (!document.fullscreenElement) return setOn(false);
    exiting.current = true;
    document.exitFullscreen().catch(() => { exiting.current = false; });
  };
  return { element, area, on, size, native: native && !covers, enter, exit, onEscape };
}

/** The largest 16:9 tiles that all fit on the screen without a gap. `columns`: undefined to choose the best number. */
export function tileSize(count: number, columns: number | undefined, { width, height }: { width: number; height: number }) {
  const options = columns ? [Math.min(columns, count)] : Array.from({ length: count }, (_, i) => i + 1);
  const best = Math.max(...options.map((c) => Math.min(width / c, (height / Math.ceil(count / c)) * (16 / 9))));
  return { width: Math.floor(best), height: Math.floor((best * 9) / 16) };
}

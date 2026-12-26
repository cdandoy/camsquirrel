import { useEffect, useLayoutEffect, useRef, useState } from 'react';

/** Shows one element on the whole screen, without the rest of the page. `size`: of the `area` in it, for the pictures. */
export function useFullScreen<T extends HTMLElement>() {
  const element = useRef<T>(null);
  const area = useRef<HTMLDivElement>(null);
  const [on, setOn] = useState(false);
  const [size, setSize] = useState({ width: window.innerWidth, height: window.innerHeight });
  /** An iPhone has no full screen for a page: the element then only covers the page, and needs a button to end this. */
  const native = !!document.documentElement.requestFullscreen;

  useEffect(() => {
    const change = () => setOn(!!element.current && document.fullscreenElement === element.current);
    if (native) document.addEventListener('fullscreenchange', change);
    return () => document.removeEventListener('fullscreenchange', change);
  }, [native]);

  useEffect(() => {
    if (!on) return;
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape' && !native) setOn(false); };
    window.addEventListener('keydown', key);
    return () => window.removeEventListener('keydown', key);
  }, [on, native]);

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
  const exit = () => { if (native) document.exitFullscreen().catch(() => {}); else setOn(false); };
  return { element, area, on, size, native, enter, exit };
}

/** The largest 16:9 tiles that all fit on the screen without a gap. `columns`: undefined to choose the best number. */
export function tileSize(count: number, columns: number | undefined, { width, height }: { width: number; height: number }) {
  const options = columns ? [Math.min(columns, count)] : Array.from({ length: count }, (_, i) => i + 1);
  const best = Math.max(...options.map((c) => Math.min(width / c, (height / Math.ceil(count / c)) * (16 / 9))));
  return { width: Math.floor(best), height: Math.floor((best * 9) / 16) };
}

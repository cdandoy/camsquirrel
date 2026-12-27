import { useLayoutEffect, useState } from 'react';

export interface Size { width: number; height: number }

/** `span`: 2 if the first camera is two columns wide and two rows high. `width`: of the other cameras. */
export interface AutoLayout { columns: number; span: 1 | 2; width: number }

/** Between the pictures. The rows are closer than the columns: a picture over several cells then also has 16:9. */
export const GAP = 16;
/** A smaller picture is hard to recognize: the page scrolls instead. */
export const MIN_WIDTH = 320;
/** An arrangement with an empty place is only good if its pictures are clearly larger. */
const INCOMPLETE = 0.85;

/** The largest 16:9 pictures that are all visible. The first one can be larger. undefined: they would be too small. */
export function autoLayout(count: number, { width, height }: Size, gap = 0, minWidth = 0): AutoLayout | undefined {
  let best: AutoLayout | undefined, bestScore = 0;
  const consider = (columns: number, span: 1 | 2) => {
    const cells = span * span + count - 1;
    const rows = Math.ceil(cells / columns);
    const complete = cells === rows * columns;
    if (span > 1 && !complete) return;
    const tile = Math.min((width - (columns - 1) * gap) / columns, ((height * 16) / 9 - (rows - 1) * gap) / rows);
    if (tile <= 0 || tile < Math.min(minWidth, width)) return;
    // The sum of the widths, not of the areas: one very large picture is not worth many small ones.
    const score = (span + count - 1) * tile * (complete ? 1 : INCOMPLETE);
    // The first one wins if two are equal, also after the rounding.
    if (score > bestScore * 1.001) {
      best = { columns, span, width: tile };
      bestScore = score;
    }
  };
  for (let columns = count; columns > 0; columns--) consider(columns, 1);
  for (let columns = count; columns > 1; columns--) consider(columns, 2);
  return best;
}

/** The space for `area` on the page without scrolling: the page minus all that is above and below the area. */
export function usePageSpace(area: HTMLElement | null): Size | undefined {
  const [size, setSize] = useState<Size>();
  useLayoutEffect(() => {
    const main = area?.closest('main');
    const page = main?.firstElementChild as HTMLElement | null | undefined;
    if (!area || !main || !page) return;
    const measure = () => {
      if (document.fullscreenElement) return; // The area is not on the page now.
      const style = getComputedStyle(main);
      const width = area.clientWidth;
      const height = Math.floor(main.clientHeight - parseFloat(style.paddingTop) - parseFloat(style.paddingBottom) - (page.offsetHeight - area.offsetHeight));
      setSize((s) => (s?.width === width && s.height === height ? s : { width, height }));
    };
    measure();
    const observer = new ResizeObserver(measure);
    for (const e of [main, page, area]) observer.observe(e);
    return () => observer.disconnect();
  }, [area]);
  return size;
}

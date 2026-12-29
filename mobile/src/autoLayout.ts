export interface Size { width: number; height: number }
export interface Tile extends Size { left: number; top: number }

/** Between the pictures. The rows are closer than the columns: a picture over several cells then also has the right ratio. */
const GAP = 4;
/** A smaller picture is hard to recognize: the list scrolls instead. */
const MIN_WIDTH = 160;
/** The pictures of a list that scrolls. */
const SCROLL_WIDTH = 320;
/** An arrangement with an empty place is only good if its pictures are clearly larger. */
const INCOMPLETE = 0.85;

/** The largest pictures that are all visible, as on the web page. The first one can be larger: `span` is then 2. `width`: of the others. */
function autoLayout(count: number, { width, height }: Size, ratio: number) {
  let best: { columns: number; span: 1 | 2; width: number } | undefined, bestScore = 0;
  const consider = (columns: number, span: 1 | 2) => {
    const cells = span * span + count - 1;
    const rows = Math.ceil(cells / columns);
    const complete = cells === rows * columns;
    if (span > 1 && !complete) return;
    const tile = Math.min((width - (columns - 1) * GAP) / columns, (height * ratio - (rows - 1) * GAP) / rows);
    if (tile < Math.min(MIN_WIDTH, width)) return;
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

/** The places of the pictures in this space, and the height of all. It is larger than the space if they would be too small. */
export function arrange(count: number, space: Size, ratio: number): { tiles: Tile[]; height: number } {
  const scrollColumns = Math.max(1, Math.floor(space.width / SCROLL_WIDTH));
  const { columns, span, width } = autoLayout(count, space, ratio)
    ?? { columns: scrollColumns, span: 1, width: (space.width - (scrollColumns - 1) * GAP) / scrollColumns };
  const stepX = width + GAP, stepY = stepX / ratio;
  const margin = (space.width - columns * stepX + GAP) / 2;
  const place = (row: number, column: number, size: number): Tile => {
    const w = size * stepX - GAP;
    return { left: margin + column * stepX, top: row * stepY, width: w, height: w / ratio };
  };
  const tiles: Tile[] = [];
  let cell = 0;
  for (let i = 0; i < count; i++, cell++) {
    // The cells that the large picture covers.
    while (span > 1 && i > 0 && cell < 2 * columns && cell % columns < 2) cell++;
    const row = Math.floor(cell / columns), inRow = Math.min(columns, count - row * columns);
    const tile = place(row, cell % columns, i === 0 ? span : 1);
    // The last row is in the middle.
    if (span === 1) tile.left += ((columns - inRow) * stepX) / 2;
    tiles.push(tile);
  }
  return { tiles, height: Math.max(0, ...tiles.map((t) => t.top + t.height)) };
}

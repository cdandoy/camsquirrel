import { Expand, Maximize, Volume2, VolumeX, X } from 'lucide-react';
import { useCallback, useEffect, useEffectEvent, useMemo, useRef, useState, type CSSProperties } from 'react';
import { Link, Navigate, useLocation, useNavigate, useSearchParams } from 'react-router';
import { getLiveSettings, type Camera, type Corner } from '../api';
import { useAuth } from '../auth';
import { autoLayout, GAP, MIN_WIDTH, usePageSpace } from '../autoLayout';
import { CameraBar } from '../components/CameraBar';
import { CameraStateBadge } from '../components/CameraStateBadge';
import { LiveVideo } from '../components/LiveVideo';
import { NoPicture } from '../components/NoPicture';
import { PlaybackBar } from '../components/PlaybackBar';
import { RecordedVideo } from '../components/RecordedVideo';
import { formatRate } from '../format';
import { tileSize, useFullScreen } from '../fullScreen';
import { PlaybackClock } from '../playbackClock';
import { useStatus } from '../status';

const LAYOUTS = ['auto', '1', '2', '3', '4'] as const;
type TileLayout = (typeof LAYOUTS)[number];
const STORAGE_KEY = 'live-columns';
/** Bit rate, video format and resolution on the tiles: off, until the preferences have a switch for it. */
const DETAILS_KEY = 'live-stream-details';

const columns: Record<TileLayout, string> = {
  // Only if the cameras do not all fit on the page, see autoLayout.
  auto: 'grid-cols-[repeat(auto-fit,minmax(min(100%,26rem),1fr))]',
  1: 'grid-cols-1',
  2: 'grid-cols-1 sm:grid-cols-2',
  3: 'grid-cols-1 sm:grid-cols-2 lg:grid-cols-3',
  4: 'grid-cols-2 lg:grid-cols-4',
};

function savedLayout(): TileLayout {
  const saved = localStorage.getItem(STORAGE_KEY);
  return LAYOUTS.find((l) => l === saved) ?? 'auto';
}

/** The playback starts this long before the motion. */
const LEAD_MS = 5_000;

/** The newest time that can play without interruption. A segment lasts 10 s, and the player looks for new ones each 10 s. */
const latestPlayable = () => Date.now() - 25_000;

function Choice({ label, options, value, onChange }: { label: string; options: readonly string[]; value: string; onChange: (value: string) => void }) {
  return (
    <div role="group" aria-label={label} className="flex items-center gap-1 rounded-lg border border-line bg-panel p-1 text-sm">
      <span className="hidden px-2 text-muted sm:inline">{label}</span>
      {options.map((o) => (
        <button key={o} type="button" aria-pressed={o === value} onClick={() => onChange(o)}
          className={`rounded-md px-3 py-1 whitespace-nowrap ${o === value ? 'bg-accent font-medium text-teal-950' : 'text-muted hover:text-slate-100'}`}>
          {o === 'auto' ? 'Auto' : o}
        </button>
      ))}
    </div>
  );
}

/** The position of the last visit, until the server answers. */
let lastPosition: Corner | undefined;

/** `position`: of the name. `bare`: on the full screen, only the name over the picture. `alone`: only the picture, see CameraBar. */
function Tile({ camera, clock, sound, position, bare, alone, onSound, onExpand }: { camera: Camera; clock?: PlaybackClock; sound: boolean; position?: Corner; bare: boolean; alone: boolean; onSound: (on: boolean) => void; onExpand: () => void }) {
  const { stream } = camera;
  const details = !clock && localStorage.getItem(DETAILS_KEY) === 'true' ? stream : undefined;
  const top = !position?.startsWith('BOTTOM'), right = !!position?.endsWith('RIGHT');
  // The gradient makes the name readable on a bright picture.
  const row = 'pointer-events-none absolute inset-x-0 flex gap-3 from-black/80 p-3';
  const name = <span className={`min-w-0 truncate font-semibold drop-shadow ${position ? '' : 'invisible'}`}>{camera.name}</span>;
  const badges = (
    <span className="flex shrink-0 gap-2">
      {!bare && !clock && camera.moving && <span className="rounded-md bg-rose-500 px-2 py-0.5 text-xs font-medium text-white">Motion</span>}
      {clock ? <span className="rounded-md bg-amber-500/20 px-2 py-0.5 text-xs font-medium text-amber-300">Recording</span> : !bare && <CameraStateBadge state={camera.state} />}
    </span>
  );
  return (
    // The keyboard has the button "Full screen".
    <div className={`relative aspect-video min-w-0 grow bg-black ${alone || bare ? '' : 'cursor-pointer'}`} onClick={alone ? undefined : onExpand}>
      {clock ? <RecordedVideo camera={camera.id} clock={clock} sound={sound} /> : camera.state === 'ONLINE' ? <LiveVideo camera={camera.id} sound={sound} /> : <NoPicture camera={camera} />}
      {!alone && (!bare || top) && (
        <header className={`${row} top-0 items-center bg-linear-to-b pb-6 ${!top || right ? 'justify-end' : bare ? '' : 'justify-between'}`}>
          {top && !right && name}
          {badges}
          {top && right && name}
        </header>
      )}
      {!alone && (!top || (!bare && (stream || clock))) && (
        <footer className={`${row} bottom-0 items-center ${top ? '' : 'bg-linear-to-t pt-6'} ${right || top ? 'justify-end' : ''}`}>
          {!top && !right && name}
          {bare ? badges : (stream || clock) && <span className={`flex items-center gap-2 text-xs tabular-nums ${right ? '' : 'ml-auto'}`}>
          {details && details.kbps > 0 && <span className="rounded bg-black/60 px-2 py-1">{formatRate(details.kbps)}</span>}
          {details && <span className="hidden rounded bg-black/60 px-2 py-1 md:inline">{details.videoCodec} {details.width}×{details.height}</span>}
          {(clock || stream?.audioCodec) && (
            <button type="button" aria-pressed={sound} aria-label={`Sound of ${camera.name}`} title={sound ? 'Turn the sound off' : 'Turn the sound on'}
              onClick={(e) => { e.stopPropagation(); onSound(!sound); }} className={`pointer-events-auto rounded bg-black/60 p-1.5 hover:text-accent ${sound ? 'text-accent' : ''}`}>
              {sound ? <Volume2 className="size-4" /> : <VolumeX className="size-4" />}
            </button>
          )}
          <button type="button" aria-label={`Show ${camera.name} on the full screen`} title="Full screen"
            className="pointer-events-auto rounded bg-black/60 p-1.5 hover:text-accent"><Expand className="size-4" /></button>
          </span>}
          {!top && right && name}
        </footer>
      )}
    </div>
  );
}

/** `fromMotion`: the playback of a motion, which belongs to the page Motion. Its address tells the way back. */
export function LivePage({ fromMotion = false }: { fromMotion?: boolean }) {
  const { cameras } = useStatus();
  const { admin } = useAuth().user;
  /** The only camera with sound. Not saved: a browser refuses sound before the first click. */
  const [sound, setSound] = useState<string>();
  const [layout, setLayout] = useState(savedLayout);
  const full = useFullScreen<HTMLDivElement>();
  const [area, setArea] = useState<HTMLDivElement | null>(null);
  const space = usePageSpace(area);
  const areaRef = useCallback((e: HTMLDivElement | null) => { full.area.current = e; setArea(e); }, [full.area]);
  /** The only camera on the full screen. undefined: all. */
  const [only, setOnly] = useState<string>();
  /** The full screen showed all cameras before, and shows them again after the only one. */
  const fromAll = useRef(false);
  /** Of the only camera: its own playback, or live during the playback of all cameras. undefined: as all cameras. */
  const [own, setOwn] = useState<PlaybackClock | 'live'>();
  const [namePosition, setNamePosition] = useState(lastPosition);
  useEffect(() => {
    getLiveSettings().then((s) => setNamePosition(lastPosition = s.namePosition), () => setNamePosition((p) => p ?? 'TOP_LEFT'));
  }, []);
  const [params, setParams] = useSearchParams();
  const at = Number(params.get('at')) || undefined;
  const { key, state } = useLocation(); // The key is different for each click, also on the same event.
  const navigate = useNavigate();
  const loaded = !!cameras;
  /** Set while all cameras play their recordings: the address has the time of a motion. */
  const clock = useMemo(
    () => (at && loaded ? new PlaybackClock(Math.min(at - LEAD_MS, latestPlayable()), cameras!.map((c) => c.id)) : undefined),
    // Not `cameras`: it changes every 3 s.
    [at, key, loaded]);
  function leavePlayback() {
    if (!fromMotion) return setParams({});
    // Motion is the previous page, with its position. In a new tab, there is no previous page.
    if ((state as { back?: boolean } | null)?.back) return navigate(-1);
    params.delete('at');
    navigate({ pathname: '/motion', search: params.toString() }, { replace: true });
  }
  const enterFull = (camera?: string) => {
    fromAll.current = full.on;
    setOnly(camera);
    if (!full.on) full.enter();
  };
  const single = full.on ? cameras?.find((c) => c.id === only) : undefined;
  const singleId = single?.id;
  /** For the cameras that are visible now. */
  const shownClock = !single || !own ? clock : own === 'live' ? undefined : own;
  const closeSingle = () => { if (fromAll.current) setOnly(undefined); else full.exit(); };
  const endSingle = useEffectEvent(() => {
    if (own === 'live') clock?.setPaused(false);
    setOwn(undefined);
  });
  useEffect(() => (singleId ? () => endSingle() : undefined), [singleId]);
  const waitForShown = useEffectEvent(() => clock?.waitFor(singleId ? [singleId] : cameras!.map((c) => c.id)));
  // The other cameras load no recordings meanwhile.
  useEffect(() => waitForShown(), [clock, singleId]);
  function playSingle(time: number) {
    if (own instanceof PlaybackClock) own.moveTo(time);
    else if (!clock) setOwn(new PlaybackClock(time, [singleId!]));
    else {
      if (own === 'live') clock.setPaused(false);
      clock.moveTo(time);
      setOwn(undefined);
    }
  }
  function liveSingle() {
    clock?.setPaused(true);
    setOwn(clock ? 'live' : undefined);
  }
  const onKey = useEffectEvent((e: KeyboardEvent) => {
    if (e.key.toLowerCase() !== 'f' || e.repeat || e.ctrlKey || e.altKey || e.metaKey) return; // Ctrl+F is the search of the browser.
    if (full.on) full.exit();
    else if (cameras?.some((c) => clock || c.enabled)) enterFull();
  });
  useEffect(() => {
    const listener = (e: KeyboardEvent) => onKey(e);
    window.addEventListener('keydown', listener);
    return () => window.removeEventListener('keydown', listener);
  }, []);
  if (fromMotion && !at) return <Navigate to="/motion" replace />;
  if (!cameras) return null;
  // A camera that is off can have recordings.
  const shown = single ? [single] : clock ? cameras : cameras.filter((c) => c.enabled);

  /** Without buttons. One camera alone has a time bar. */
  const bare = full.on && !single;
  const gap = full.on ? 0 : GAP;
  const auto = layout !== 'auto' ? undefined : full.on ? autoLayout(shown.length, full.size) : space && autoLayout(shown.length, space, GAP, MIN_WIDTH);
  // On the full screen, tileSize centers the last row if all pictures have the same size.
  const grid = auto && (!full.on || auto.span > 1) ? auto : undefined;
  const size = full.on && !grid ? tileSize(shown.length, layout === 'auto' ? undefined : Number(layout), full.size) : undefined;
  const gridStyle: CSSProperties | undefined = grid && {
    gridTemplateColumns: `repeat(${grid.columns}, ${grid.width}px)`, gridAutoRows: (grid.width * 9) / 16, columnGap: gap, rowGap: (gap * 9) / 16,
  };
  const areaClass = grid ? `grid justify-center ${full.on ? 'min-h-0 flex-1 content-center overflow-hidden' : 'grow content-start'}`
    : full.on ? 'flex min-h-0 flex-1 flex-wrap content-center justify-center overflow-hidden' : `grid grow content-start gap-4 ${columns[layout]}`;

  return (
    // At least as high as the page, for the bar at its bottom.
    <div className="flex min-h-full flex-col">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <h1 className="mr-auto text-xl font-semibold">{fromMotion ? 'Motion' : 'Live'}</h1>
        <Choice label="Per row" options={LAYOUTS} value={layout}
          onChange={(l) => { setLayout(l as TileLayout); localStorage.setItem(STORAGE_KEY, l); }} />
        {shown.length > 0 && <button type="button" className="btn" title="Only the cameras, on the full screen (F)" onClick={() => enterFull()}><Maximize className="size-4" />Full screen</button>}
      </div>
      <div ref={full.element} data-full={full.on || undefined}
        className={`group/live ${full.on ? 'fixed inset-0 z-50 flex flex-col bg-black' : 'flex grow flex-col gap-4'}`}>
        {clock && !single && <PlaybackBar key={clock.id} clock={clock} latest={latestPlayable} fullScreen={full.on} back={fromMotion ? 'Back to Motion' : 'Back to live'} onBack={leavePlayback} />}
        {shown.length === 0
          ? <div className="panel p-10 text-center text-muted">No camera is on. {admin && <Link to="/cameras" className="text-accent hover:underline">Add a camera</Link>}</div>
          : <div ref={areaRef} style={gridStyle} className={areaClass}>{shown.map((c, i) => (
            <article key={c.id} style={grid && i === 0 ? { gridArea: `span ${grid.span} / span ${grid.span}` } : size} className={full.on ? 'flex' : 'flex self-start overflow-hidden rounded-xl border border-line'}>
              <Tile camera={c} clock={shownClock} sound={sound === c.id} position={namePosition} bare={bare} alone={!!single} onSound={(on) => setSound(on ? c.id : undefined)}
                onExpand={() => enterFull(c.id)} />
            </article>
          ))}</div>}
        {single && <CameraBar key={single.id} camera={single} clock={shownClock} latest={latestPlayable} sound={sound === single.id}
          onSound={(on) => setSound(on ? single.id : undefined)} onPlay={playSingle} onLive={liveSingle} onClose={closeSingle} onEscape={full.onEscape} />}
        {bare && !full.native && <button type="button" aria-label="End the full screen" onClick={full.exit} className="absolute top-3 right-3 rounded bg-black/60 p-2"><X className="size-5" /></button>}
      </div>
    </div>
  );
}

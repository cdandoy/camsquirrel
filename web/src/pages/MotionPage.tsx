import { Download, ImageOff } from 'lucide-react';
import { useEffect, useRef, useState, type MouseEvent, type ReactNode } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import { getEvents, photoUrl, videoUrl, type MotionEvent, type Photo, type Thing } from '../api';
import { message } from '../format';
import { useStatus } from '../status';
import { THINGS, ThingBadges, thingsOf } from '../things';

const LIMIT = 1000;
/** Before and after the motion, in the downloaded video. */
const MARGIN_MS = 5000;

/** The date in the local time zone, as an input of the type date needs it. */
const isoDate = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

function formatDuration(ms: number) {
  const seconds = Math.max(1, Math.round(ms / 1000));
  return seconds < 60 ? `${seconds} s` : `${Math.floor(seconds / 60)} min ${seconds % 60} s`;
}

/** The recording of the event is complete after this time, and so are its photos. */
const PHOTO_WAIT_MS = 30_000;

const PICTURE = 'relative block aspect-video bg-black hover:brightness-110';

/** The motion that the user opened last. `photo`: the one that was selected. */
interface Opened {
  event: number;
  photo?: number;
}

/**
 * A large photo that opens the recording, and the other photos of the same motion.
 * `opened`: set if this motion was opened last. `address`: of the playback. `onOpen`: goes there.
 */
function EventCard({ event, name, show, opened, address, onOpen }: { event: MotionEvent; name: string; show: string; opened?: Opened; address: (at: number, opened: Opened) => string; onOpen: (at: number, opened: Opened) => void }) {
  const [chosen, setChosen] = useState(opened?.photo);
  // First the photo that shows what the user looks for, then one that shows anything.
  const find = (test: (p: Photo) => boolean | undefined) => event.photos.find(test)?.id;
  const best = find((p) => p.id === chosen) ?? find((p) => p.things?.includes(show as Thing)) ?? find((p) => !!p.things?.length);
  const selected = Math.max(0, event.photos.findIndex((p) => p.id === best));
  const photo = event.photos[selected];
  const at = photo?.takenAt ?? event.startedAt;
  const here = { event: event.id, photo: photo?.id };
  const open = (e: MouseEvent) => {
    if (e.button || e.ctrlKey || e.metaKey || e.shiftKey || e.altKey) return; // The browser opens another tab.
    e.preventDefault();
    onOpen(at, here);
  };
  const picture = (children: ReactNode) => event.video || !photo
    ? <Link to={address(at, here)} onClick={open} title="Play the recordings of all cameras" className={PICTURE}>{children}</Link>
    : <a href={photoUrl(photo)} target="_blank" rel="noreferrer" title="Open the photo: there is no recording of this motion" className={PICTURE}>{children}</a>;
  return (
    <li aria-current={opened && 'true'} data-opened={opened && ''} className={`panel relative flex min-w-0 flex-col overflow-hidden text-sm ${opened ? 'ring-2 ring-accent' : ''}`}>
      {opened && <span className="pointer-events-none absolute top-2 left-2 z-10 rounded-md bg-accent px-2 py-0.5 text-xs font-medium text-teal-950">Last opened</span>}
      {picture(photo
        ? <img src={photoUrl(photo)} alt={`${name} at ${new Date(at).toLocaleTimeString()}`} loading="lazy" className="h-full w-full object-contain" />
        : (
          <span className="flex h-full flex-col items-center justify-center gap-2 text-muted">
            <ImageOff className="size-6" aria-hidden />
            {Date.now() - event.startedAt < PHOTO_WAIT_MS ? 'The photo comes in some seconds' : 'No photo'}
          </span>
        ))}
      {event.photos.length > 1 && (
        <div className="flex gap-1 overflow-x-auto p-1">
          {event.photos.map((p, i) => (
            <button key={p.id} type="button" aria-pressed={i === selected} onClick={() => setChosen(p.id)}
              aria-label={`Photo of ${new Date(p.takenAt).toLocaleTimeString()}`} title={new Date(p.takenAt).toLocaleTimeString()}
              className={`aspect-video h-10 shrink-0 overflow-hidden rounded border-2 ${i === selected ? 'border-accent' : 'border-transparent opacity-70 hover:opacity-100'}`}>
              <img src={photoUrl(p)} alt="" loading="lazy" className="h-full w-full object-cover" />
            </button>
          ))}
        </div>
      )}
      <p className="mt-auto flex flex-wrap items-center gap-x-3 gap-y-1 px-3 py-2">
        <span className="font-medium">{name}</span>
        <span className="tabular-nums">{new Date(at).toLocaleTimeString()}</span>
        <ThingBadges things={thingsOf(event)} />
        <span className="ml-auto text-muted tabular-nums">{formatDuration(event.endedAt - event.startedAt)}</span>
        {event.video ? <a href={videoUrl(event.cameraId, event.startedAt - MARGIN_MS, event.endedAt + MARGIN_MS)} download title="Download the video" aria-label={`Download the video of ${name}`}
          className="rounded p-1 text-muted hover:text-slate-100"><Download className="size-4" /></a> : <span className="text-muted">Only photos</span>}
      </p>
    </li>
  );
}

/** The motions of one day. */
export function MotionPage() {
  const { cameras } = useStatus();
  // In the address, so that the Back button of the browser returns to them.
  const [params, setParams] = useSearchParams();
  const day = params.get('day') ?? isoDate(new Date());
  const camera = params.get('camera') ?? '';
  const show = params.get('show') ?? '';
  const opened: Opened | undefined = params.has('event') ? { event: Number(params.get('event')), photo: Number(params.get('photo')) || undefined } : undefined;
  const { state } = useLocation();
  const navigate = useNavigate();
  const list = useRef<HTMLUListElement>(null);
  const change = (name: string, value: string) => setParams((p) => {
    p.delete('event');
    p.delete('photo');
    if (value) p.set(name, value);
    else p.delete(name);
    return p;
  }, { replace: true });
  const [events, setEvents] = useState<MotionEvent[]>();
  const [error, setError] = useState<string>();

  /** The address of this page with the opened motion. The day is always in it: the return can be after midnight. */
  const withOpened = (o: Opened) => {
    const p = new URLSearchParams(params);
    p.set('day', day);
    p.set('event', String(o.event));
    if (o.photo) p.set('photo', String(o.photo));
    else p.delete('photo');
    return p;
  };
  const address = (at: number, o: Opened) => {
    const p = withOpened(o);
    p.set('at', String(at));
    return `/motion/play?${p}`;
  };
  /** First this page remembers the motion and its position, for Escape and for the Back button of the browser. */
  const open = async (at: number, o: Opened) => {
    const scroll = list.current?.closest('main')?.scrollTop;
    await navigate({ search: withOpened(o).toString() }, { replace: true, state: { scroll } });
    navigate(address(at, o), { state: { back: true } });
  };

  useEffect(() => {
    const from = new Date(`${day}T00:00`);
    if (isNaN(from.getTime())) return;
    const to = new Date(from);
    to.setDate(to.getDate() + 1);
    let current = true;
    const load = () => getEvents(from.getTime(), to.getTime(), camera || undefined).then((e) => {
      if (!current) return;
      setEvents(e);
      setError(undefined);
    }, (e) => current && setError(message(e)));
    setEvents(undefined);
    load();
    const timer = setInterval(load, 5000);
    return () => { current = false; clearInterval(timer); };
  }, [day, camera]);

  const shown = events?.filter((e) => cameras?.some((c) => c.id === e.cameraId)
    && (!show || (show === 'NOTHING' ? thingsOf(e).length === 0 : thingsOf(e).includes(show as Thing))));
  // Once, when the list is there after the playback. The next refresh must not move the page.
  const returned = useRef(!opened);
  const ready = !!shown;
  useEffect(() => {
    if (!ready || returned.current) return;
    returned.current = true;
    const card = list.current?.querySelector<HTMLElement>('[data-opened]');
    if (!card) return;
    const scroll = (state as { scroll?: number } | null)?.scroll;
    if (scroll !== undefined) card.closest('main')!.scrollTop = scroll;
    // Newer motions can have moved it.
    card.scrollIntoView({ block: scroll === undefined ? 'center' : 'nearest' });
    card.querySelector<HTMLElement>('a')?.focus({ preventScroll: true });
  }, [ready]);
  return (
    <>
      <div className="mb-4 flex flex-wrap items-center gap-3">
        <h1 className="mr-auto text-xl font-semibold">Motion</h1>
        <select aria-label="What to show" value={show} onChange={(e) => change('show', e.target.value)} className="input w-auto">
          <option value="">All motions</option>
          {Object.entries(THINGS).map(([id, t]) => <option key={id} value={id}>{t.plural}</option>)}
          <option value="NOTHING">Nothing recognized</option>
        </select>
        <select aria-label="Camera" value={camera} onChange={(e) => change('camera', e.target.value)} className="input w-auto">
          <option value="">All cameras</option>
          {cameras?.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
        </select>
        <input aria-label="Day" type="date" value={day} max={isoDate(new Date())} onChange={(e) => change('day', e.target.value)} className="input w-auto" />
      </div>
      {error && <p role="alert" className="mb-3 text-sm text-red-300">{error}</p>}
      {shown?.length === 0 && <p className="panel p-10 text-center text-sm text-muted">{show ? 'No such motion on this day.' : 'No motion on this day.'}</p>}
      <ul ref={list} className="grid grid-cols-[repeat(auto-fill,minmax(min(100%,20rem),1fr))] gap-4">
        {shown?.map((e) => <EventCard key={e.id} event={e} show={show} name={cameras!.find((c) => c.id === e.cameraId)!.name}
          opened={e.id === opened?.event ? opened : undefined} address={address} onOpen={open} />)}
      </ul>
      {events?.length === LIMIT && <p className="mt-3 text-sm text-muted">Only the last {LIMIT} motions of the day are shown.</p>}
    </>
  );
}

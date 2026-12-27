import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { formatBytes } from '../format';
import { useStatus } from '../status';
import { UnlockedBadge } from './Unlock';

function Clock() {
  const [now, setNow] = useState(() => new Date());
  useEffect(() => {
    const timer = setInterval(() => setNow(new Date()), 1000);
    return () => clearInterval(timer);
  }, []);
  return <time className="hidden text-muted tabular-nums md:block">{now.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'medium' })}</time>;
}

function Value({ label, title, children, className = '' }: { label: string; title?: string; children: string; className?: string }) {
  return <span className={`text-muted ${className}`} title={title}>{label} <b className="font-semibold text-slate-100 tabular-nums">{children}</b></span>;
}

function Health() {
  const { cameras, error } = useStatus();
  if (error) return <Badge tone="red">{error}</Badge>;
  if (!cameras) return <Badge tone="grey">Loading…</Badge>;
  const enabled = cameras.filter((c) => c.enabled);
  const online = enabled.filter((c) => c.state === 'ONLINE').length;
  if (!enabled.length) return <Badge tone="grey">No camera</Badge>;
  return <Badge tone={online === enabled.length ? 'green' : 'amber'}>{`${online} / ${enabled.length} cameras online`}</Badge>;
}

const tones = {
  green: 'bg-emerald-500/15 text-emerald-300',
  amber: 'bg-amber-500/15 text-amber-300',
  red: 'bg-red-500/15 text-red-300',
  grey: 'bg-slate-500/15 text-slate-300',
};

function Badge({ tone, children }: { tone: keyof typeof tones; children: string }) {
  return (
    <span role="status" className={`inline-flex items-center gap-2 rounded-full px-3 py-1 font-medium ${tones[tone]}`}>
      <i className="size-2 shrink-0 rounded-full bg-current" />{children}
    </span>
  );
}

/** What has a place next to the controls: the left and the right side, only the left one, or none. undefined: the page has no controls. */
type Room = 'both' | 'left' | 'none' | undefined;

/** A side without a place keeps its size, to see when it fits again. */
const AWAY = 'invisible absolute';

/** `controls`: gets the place for the controls of the page, see TopControls. They are in the center, and more important than the rest. */
export function TopBar({ controls }: { controls: (place: HTMLElement | null) => void }) {
  const { system, error } = useStatus();
  const header = useRef<HTMLElement>(null), left = useRef<HTMLDivElement>(null), right = useRef<HTMLDivElement>(null);
  const [center, setCenter] = useState<HTMLDivElement | null>(null);
  const [room, setRoom] = useState<Room>();
  useLayoutEffect(() => {
    if (!center) return;
    const measure = () => {
      const style = getComputedStyle(header.current!);
      const width = (e: HTMLElement | null) => e?.getBoundingClientRect().width ?? 0;
      const gap = parseFloat(style.columnGap);
      let free = header.current!.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight) - width(center);
      if (!width(center)) return setRoom(undefined);
      free -= width(left.current) + gap;
      if (free < 0) return setRoom('none');
      setRoom(free < width(right.current) + gap ? 'left' : 'both');
    };
    measure();
    const observer = new ResizeObserver(measure);
    for (const e of [header.current, left.current, center, right.current]) if (e) observer.observe(e);
    return () => observer.disconnect();
  }, [center, !system]);
  const place = useCallback((e: HTMLDivElement | null) => { setCenter(e); controls(e); }, [controls]);
  // An error is always visible, if necessary in a row above the controls.
  const leftClass = !room ? 'flex-wrap' : `max-w-full justify-self-start overflow-hidden whitespace-nowrap ${room === 'none' && !error ? AWAY : ''}`;
  return (
    <header ref={header} className={`relative min-h-[3.3125rem] shrink-0 items-center gap-x-6 gap-y-2 overflow-hidden border-b border-line bg-panel px-4 py-3 text-sm lg:px-6 ${!room ? 'flex flex-wrap' : room === 'none' ? 'flex flex-wrap justify-center' : 'grid grid-cols-[minmax(max-content,1fr)_auto_minmax(max-content,1fr)]'}`}>
      <div ref={left} className={`flex items-center gap-x-6 gap-y-2 ${leftClass}`}>
        <Clock />
        <Health />
        <UnlockedBadge />
      </div>
      {/* Two lines only on a very small phone. The negative margin: the row is as high as on a page without controls. */}
      <div ref={place} className="col-start-2 -my-1.5 flex w-max max-w-[calc(100vw-2rem)] flex-wrap items-center justify-center gap-3 empty:hidden" />
      {system && (
        <div ref={right} className={`flex items-center gap-x-5 gap-y-1 ${!room ? 'ml-auto flex-wrap' : `col-start-3 justify-self-end whitespace-nowrap ${room === 'both' ? '' : AWAY}`}`}>
          <Value label="CPU" title="Whole computer" className="hidden md:inline">{`${system.cpuPercent} %`}</Value>
          <Value label="RAM" title="Whole computer" className="hidden md:inline">
            {`${Math.round((system.memoryUsed / system.memoryTotal) * 100)} %`}
          </Value>
          <Value label="Disk free">{formatBytes(system.diskFree)}</Value>
          <Value label="Recordings" title="On the local disk">{formatBytes(system.recordingBytes)}</Value>
          {system.remote && (system.remote.enabled || system.remote.recordingBytes > 0) && (
            <Value label="S3" title={system.remote.pendingBytes ? `${formatBytes(system.remote.pendingBytes)} wait for their upload` : 'Everything is uploaded'}>
              {formatBytes(system.remote.recordingBytes) + (system.remote.pendingBytes ? ` (+${formatBytes(system.remote.pendingBytes)})` : '')}
            </Value>
          )}
        </div>
      )}
    </header>
  );
}

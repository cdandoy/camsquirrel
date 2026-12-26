import { useEffect, useState } from 'react';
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

export function TopBar() {
  const { system } = useStatus();
  return (
    <header className="flex shrink-0 flex-wrap items-center gap-x-6 gap-y-2 border-b border-line bg-panel px-4 py-3 text-sm lg:px-6">
      <Clock />
      <Health />
      <UnlockedBadge />
      {system && (
        <div className="ml-auto flex flex-wrap items-center gap-x-5 gap-y-1">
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

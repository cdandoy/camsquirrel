import type { CameraState } from '../api';

const states: Record<CameraState, [string, string]> = {
  ONLINE: ['Online', 'bg-emerald-500/20 text-emerald-300'],
  OFFLINE: ['Offline', 'bg-red-500/20 text-red-300'],
  LOGIN_REFUSED: ['Login refused', 'bg-amber-500/20 text-amber-300'],
  DISABLED: ['Off', 'bg-slate-500/20 text-slate-300'],
};

export function CameraStateBadge({ state }: { state: CameraState }) {
  const [label, style] = states[state];
  return <span className={`inline-block rounded-md px-2 py-0.5 text-xs font-medium whitespace-nowrap ${style}`}>{label}</span>;
}

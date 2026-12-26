/** `reason`: why the switch cannot be used now. */
export function Switch({ on, label, reason, disabled, onChange }: { on: boolean; label: string; reason?: string; disabled?: boolean; onChange: (on: boolean) => void }) {
  return (
    <button type="button" role="switch" aria-checked={on} aria-label={label} title={reason ?? (on ? 'Turn off' : 'Turn on')}
      disabled={disabled || !!reason} onClick={() => onChange(!on)}
      className={`mx-auto flex h-5 w-9 items-center rounded-full p-0.5 transition disabled:opacity-40 ${on ? 'bg-accent' : 'bg-slate-600'}`}>
      <span className={`size-4 rounded-full bg-white transition ${on ? 'translate-x-4' : ''}`} />
    </button>
  );
}

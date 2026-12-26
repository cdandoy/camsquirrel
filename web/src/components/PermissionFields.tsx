import type { Permissions } from '../api';
import { useStatus } from '../status';

export const NO_PERMISSIONS: Permissions = { admin: false, allCameras: true, cameras: [] };
/** A viewer without a camera sees nothing: probably a mistake. */
export const isComplete = (p: Permissions) => p.admin || p.allCameras || p.cameras.length > 0;

function Option({ checked, onSelect, label, hint }: { checked: boolean; onSelect: () => void; label: string; hint: string }) {
  return (
    <label className={`flex cursor-pointer gap-3 rounded-lg border p-3 ${checked ? 'border-accent bg-accent/10' : 'border-line'}`}>
      <input type="radio" name="permissions" checked={checked} onChange={onSelect} className="mt-0.5 size-4 accent-accent" />
      <span>{label}<span className="block text-xs text-muted">{hint}</span></span>
    </label>
  );
}

/** What a user can see and do. */
export function PermissionFields({ value, onChange }: { value: Permissions; onChange: (value: Permissions) => void }) {
  const cameras = useStatus().cameras ?? [];
  const some = !value.admin && !value.allCameras;
  const toggle = (id: string, on: boolean) => onChange({ ...value, cameras: on ? [...value.cameras, id] : value.cameras.filter((c) => c !== id) });
  return (
    <fieldset className="space-y-2 text-sm">
      <legend className="mb-2 font-medium">What can this user do?</legend>
      <Option checked={!value.admin && value.allCameras} onSelect={() => onChange({ ...value, admin: false, allCameras: true })}
        label="Watch all cameras" hint="Live and recordings, also of the cameras that you add later." />
      <Option checked={some} onSelect={() => onChange({ ...value, admin: false, allCameras: false })}
        label="Watch only some cameras" hint="Live and recordings of the cameras that you choose." />
      {some && (
        <div className="grid gap-2 py-1 pl-10 sm:grid-cols-2">
          {cameras.map((c) => (
            <label key={c.id} className="flex items-center gap-2">
              <input type="checkbox" checked={value.cameras.includes(c.id)} onChange={(e) => toggle(c.id, e.target.checked)} className="size-4 accent-accent" />{c.name}
            </label>
          ))}
        </div>
      )}
      <Option checked={value.admin} onSelect={() => onChange({ ...value, admin: true, allCameras: true })}
        label="Administrator" hint="Everything: also cameras, settings and users." />
    </fieldset>
  );
}

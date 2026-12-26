import { ChevronLeft } from 'lucide-react';
import { Link, useParams } from 'react-router';
import { CameraForm } from '../components/CameraForm';
import { CameraStateBadge } from '../components/CameraStateBadge';
import { Tabs } from '../components/Tabs';
import { ZoneEditor } from '../components/ZoneEditor';
import { useStatus } from '../status';

const tabs = [
  { id: '', label: 'Settings' },
  { id: 'zones', label: 'Motion zones' },
];

export function CameraPage() {
  const { id, tab = '' } = useParams();
  const { cameras, refresh } = useStatus();
  if (!cameras) return null;
  const camera = cameras.find((c) => c.id === id && !c.readOnly);
  return (
    <div className="max-w-5xl space-y-4">
      <div>
        <Link to="/cameras" className="inline-flex items-center gap-1 text-sm text-muted hover:text-slate-100"><ChevronLeft className="size-4" />Cameras</Link>
        {camera && (
          <div className="mt-1 flex items-center gap-3">
            <h1 className="min-w-0 truncate text-xl font-semibold">{camera.name}</h1>
            <CameraStateBadge state={camera.state} />
          </div>
        )}
      </div>
      {!camera ? <p className="text-sm">This camera does not exist.</p> : (
        <>
          <Tabs label="Camera" base={`/cameras/${camera.id}`} tabs={tabs} />
          {/* The key: `camera` is a new object every 3 s, and an unsaved change must stay. */}
          {tab === '' && <section className="panel max-w-xl p-5"><CameraForm key={camera.id} camera={camera} onSaved={refresh} /></section>}
          {tab === 'zones' && <ZoneEditor key={camera.id} camera={camera} />}
        </>
      )}
    </div>
  );
}

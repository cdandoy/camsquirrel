import { Car, PawPrint, UserRound, type LucideIcon } from 'lucide-react';
import type { MotionEvent, Thing } from './api';

export const THINGS: Record<Thing, { label: string; plural: string; icon: LucideIcon }> = {
  PERSON: { label: 'Person', plural: 'People', icon: UserRound },
  PET: { label: 'Pet', plural: 'Pets', icon: PawPrint },
  CAR: { label: 'Car', plural: 'Cars', icon: Car },
};

const ORDER = Object.keys(THINGS) as Thing[];

/** What at least one photo of the motion shows. */
export const thingsOf = (event: MotionEvent) => ORDER.filter((t) => event.photos.some((p) => p.things?.includes(t)));

export function ThingBadges({ things }: { things: Thing[] }) {
  return things.map((t) => {
    const { label, icon: Icon } = THINGS[t];
    return <span key={t} className="inline-flex items-center gap-1 rounded bg-raised px-1.5 py-0.5 text-xs"><Icon className="size-3.5 text-accent" aria-hidden />{label}</span>;
  });
}

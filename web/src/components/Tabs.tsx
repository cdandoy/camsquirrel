import { NavLink } from 'react-router';

export const TAB_LIST = 'flex flex-wrap gap-x-1 border-b border-line text-sm';
export const tabClass = (active: boolean) => `-mb-px border-b-2 px-3 py-2 whitespace-nowrap ${active ? 'border-accent font-medium text-accent' : 'border-transparent text-muted hover:text-slate-100'}`;

/** The tab is in the address: a reload and the Back button of the browser keep it. The first tab has the id ''. */
export function Tabs({ label, base, tabs }: { label: string; base: string; tabs: { id: string; label: string }[] }) {
  return (
    <nav aria-label={label} className={TAB_LIST}>
      {tabs.map((t) => (
        <NavLink key={t.id} to={`${base}${t.id && `/${t.id}`}`} end
          className={({ isActive }) => tabClass(isActive)}>{t.label}</NavLink>
      ))}
    </nav>
  );
}

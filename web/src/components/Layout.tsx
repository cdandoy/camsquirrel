import { Activity, LayoutGrid, PanelLeftClose, PanelLeftOpen, Settings, Video, type LucideIcon } from 'lucide-react';
import { useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { NavLink, Outlet, useOutletContext } from 'react-router';
import { useAuth } from '../auth';
import { TopBar } from './TopBar';

const COLLAPSED_KEY = 'nav-collapsed';
/** On a wide screen, the name fades while the width of the navigation changes. The icon does not move. */
const name = 'sr-only whitespace-nowrap transition-opacity duration-200 motion-reduce:transition-none lg:not-sr-only lg:group-data-collapsed/nav:opacity-0';

function NavItem({ to, icon: Icon, label }: { to: string; icon: LucideIcon; label: string }) {
  return (
    <NavLink to={to} end={to === '/'} title={label}
      className={({ isActive }) => `flex items-center gap-3 overflow-hidden rounded-lg px-3 py-2.5 text-sm font-medium transition ${
        isActive ? 'bg-accent/15 text-accent' : 'text-muted hover:bg-raised hover:text-slate-100'}`}>
      <Icon className="size-5 shrink-0" aria-hidden />
      <span className={name}>{label}</span>
    </NavLink>
  );
}

/** The controls of a page, in the top row. */
export function TopControls({ children }: { children: ReactNode }) {
  const place = useOutletContext<HTMLElement | null>();
  return place && createPortal(children, place);
}

/** Left navigation on a computer: with the names on a wide screen, unless the user collapses it. Bottom navigation on a phone. */
export function Layout() {
  const { admin } = useAuth().user;
  const [collapsed, setCollapsed] = useState(() => localStorage.getItem(COLLAPSED_KEY) === 'true');
  const [controls, setControls] = useState<HTMLElement | null>(null);
  const collapse = () => {
    localStorage.setItem(COLLAPSED_KEY, String(!collapsed));
    setCollapsed(!collapsed);
  };
  const Toggle = collapsed ? PanelLeftOpen : PanelLeftClose;
  return (
    <div className="flex h-dvh flex-col-reverse sm:flex-row">
      <nav aria-label="Main" data-collapsed={collapsed || undefined} className="group/nav flex shrink-0 justify-around gap-1 border-t border-line bg-panel p-2 sm:flex-col sm:justify-start sm:border-t-0 sm:border-r sm:p-3 lg:w-52 lg:transition-[width] lg:duration-200 lg:data-collapsed:w-[4.3125rem] motion-reduce:transition-none">
        <NavLink to="/" className="mb-4 hidden items-center gap-3 overflow-hidden px-2 py-1 font-semibold sm:flex">
          <img src="/icon-192.png" alt="" className="size-8 max-w-none shrink-0" />
          <span className={name}>CamSquirrel</span>
        </NavLink>
        <NavItem to="/" icon={LayoutGrid} label="Live" />
        <NavItem to="/motion" icon={Activity} label="Motion" />
        {admin && <NavItem to="/cameras" icon={Video} label="Cameras" />}
        <div className="hidden grow sm:block" />
        <NavItem to="/settings" icon={Settings} label="Settings" />
        <button type="button" onClick={collapse} aria-expanded={!collapsed} title={collapsed ? 'Show the names' : 'Show only the icons'}
          className="hidden items-center gap-3 overflow-hidden rounded-lg px-3 py-2.5 text-sm font-medium text-muted transition hover:bg-raised hover:text-slate-100 lg:flex">
          <Toggle className="size-5 shrink-0" aria-hidden /><span className={name}>{collapsed ? 'Expand' : 'Collapse'}</span>
        </button>
      </nav>
      <div className="flex min-h-0 min-w-0 grow flex-col">
        <TopBar controls={setControls} />
        <main className="grow overflow-y-auto p-4 lg:p-6"><Outlet context={controls} /></main>
      </div>
    </div>
  );
}

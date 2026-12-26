import type { ReactNode } from 'react';

/** One action of a list: what it does on the left, its button on the right. All buttons have the same width. */
export function ActionRow({ title, description, status, error, children }: { title: string; description: string; status?: string; error?: string; children: ReactNode }) {
  return (
    <li className="flex flex-col gap-3 px-5 py-4 sm:flex-row sm:items-center sm:justify-between sm:gap-6">
      <div className="min-w-0">
        <h3 className="font-medium">{title}</h3>
        <p className="mt-0.5 text-muted">{description}</p>
        {status && <p role="status" className="mt-1 text-emerald-300">{status}</p>}
        {error && <p role="alert" className="mt-1 text-red-300">{error}</p>}
      </div>
      <div className="shrink-0 sm:w-44 [&>.btn]:w-full">{children}</div>
    </li>
  );
}

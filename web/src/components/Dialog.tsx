import { X } from 'lucide-react';
import { useEffect, useRef, type ReactNode } from 'react';

/** A modal window. The Escape key closes it. */
export function Dialog({ title, onClose, children }: { title: string; onClose: () => void; children: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current!;
    dialog.showModal();
    // By default, the focus goes to the Close button.
    dialog.querySelector<HTMLElement>('form input, footer button')?.focus();
    return () => dialog.close();
  }, []);
  return (
    <dialog ref={ref} aria-label={title} onCancel={(e) => { e.preventDefault(); onClose(); }}
      className="panel m-auto w-full max-w-lg text-slate-100 backdrop:bg-black/70">
      <header className="flex items-center justify-between border-b border-line px-5 py-3">
        <h2 className="font-semibold">{title}</h2>
        <button type="button" onClick={onClose} aria-label="Close" className="rounded p-1 text-muted hover:text-slate-100"><X className="size-5" /></button>
      </header>
      <div className="p-5">{children}</div>
    </dialog>
  );
}

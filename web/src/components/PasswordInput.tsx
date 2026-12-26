import { Eye, EyeOff } from 'lucide-react';
import { useState, type InputHTMLAttributes } from 'react';

/** A field for a password or another secret. The icon on the right shows and hides the text. `className`: for the frame. */
export function PasswordInput({ className = 'mt-1', ...input }: Omit<InputHTMLAttributes<HTMLInputElement>, 'type'>) {
  const [shown, setShown] = useState(false);
  const Icon = shown ? EyeOff : Eye;
  const label = shown ? 'Hide the text' : 'Show the text';
  return (
    <span className={`relative block ${className}`}>
      <input {...input} type={shown ? 'text' : 'password'} autoCapitalize="none" spellCheck={false} className="input pr-10" />
      <button type="button" onClick={() => setShown(!shown)} aria-label={label} title={label}
        className="absolute inset-y-0 right-0 grid w-10 place-items-center rounded-lg text-muted hover:text-slate-100"><Icon className="size-4" aria-hidden /></button>
    </span>
  );
}

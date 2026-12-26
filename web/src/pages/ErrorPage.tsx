import { useRouteError } from 'react-router';
import { message } from '../format';

/** Replaces a page that failed. */
export function ErrorPage() {
  const error = useRouteError();
  return (
    <div role="alert" className="panel p-10 text-center text-sm">
      <p className="font-semibold">This page has a problem.</p>
      <p className="mt-2 text-muted">{message(error)}</p>
      <button type="button" className="btn btn-primary mt-5" onClick={() => location.reload()}>Load the page again</button>
    </div>
  );
}

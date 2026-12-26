import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { createBrowserRouter, Navigate, Outlet, RouterProvider } from 'react-router';
import { AuthProvider, useAuth } from './auth';
import { Layout } from './components/Layout';
import { UnlockDialog } from './components/Unlock';
import { CameraPage } from './pages/CameraPage';
import { CamerasPage } from './pages/CamerasPage';
import { DevicePage } from './pages/DevicePage';
import { ErrorPage } from './pages/ErrorPage';
import { JoinPage } from './pages/JoinPage';
import { LivePage } from './pages/LivePage';
import { MotionPage } from './pages/MotionPage';
import { SettingsPage } from './pages/SettingsPage';
import { WelcomePage } from './pages/WelcomePage';
import { StatusProvider } from './status';
import './style.css';

/** The server refuses the requests of the others anyway. */
function ForAdministrators() {
  return useAuth().user.admin ? <Outlet /> : <p className="text-sm text-muted">Only an administrator can open this page.</p>;
}

const router = createBrowserRouter([
  {
    element: <Layout />,
    children: [{
      // Inside the layout, so that the navigation still works after an error.
      errorElement: <ErrorPage />,
      children: [
        { index: true, element: <LivePage /> },
        { path: 'motion', element: <MotionPage /> },
        { path: 'motion/play', element: <LivePage fromMotion /> },
        {
          element: <ForAdministrators />,
          children: [
            { path: 'cameras', element: <CamerasPage /> },
            { path: 'cameras/:id/:tab?', element: <CameraPage /> },
            { path: 'welcome/:choice?', element: <WelcomePage /> },
            { path: 'users', element: <Navigate to="/settings/users" replace /> },
          ],
        },
        { path: 'settings/:tab?', element: <SettingsPage /> },
        { path: 'account/:tab?', element: <Navigate to="/settings" replace /> },
        { path: '*', element: <p>This page does not exist.</p> },
      ],
    }],
  },
]);

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    {location.pathname === '/join' ? <JoinPage /> : location.pathname === '/device' ? <DevicePage /> : (
      <AuthProvider>
        <StatusProvider>
          <RouterProvider router={router} />
          <UnlockDialog />
        </StatusProvider>
      </AuthProvider>
    )}
  </StrictMode>,
);

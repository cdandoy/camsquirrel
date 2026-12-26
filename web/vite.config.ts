import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig, loadEnv } from 'vite';

// The ports of this folder, see .env.example.
const env = loadEnv('', '..', ['CAMSQUIRREL_', 'MICRONAUT_']);
// Another backend, for a test next to the normal one.
const backend = env.CAMSQUIRREL_BACKEND ?? `http://127.0.0.1:${env.MICRONAUT_SERVER_PORT ?? 8480}`;

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    // Also for the phones in the network. The backend itself listens on this computer only.
    host: true,
    port: Number(env.CAMSQUIRREL_WEB_PORT ?? 5480),
    strictPort: true,
    proxy: {
      // xfwd: the backend must know which requests come from another computer.
      '/api': { target: backend, xfwd: true },
    },
  },
});

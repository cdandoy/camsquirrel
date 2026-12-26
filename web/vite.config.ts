import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

// Another backend, for a test next to the normal one.
const backend = process.env.CAMSQUIRREL_BACKEND ?? 'http://127.0.0.1:8480';

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    // Also for the phones in the network. The backend itself listens on this computer only.
    host: true,
    port: 5480,
    strictPort: true,
    proxy: {
      // xfwd: the backend must know which requests come from another computer.
      '/api': { target: backend, xfwd: true },
    },
  },
});

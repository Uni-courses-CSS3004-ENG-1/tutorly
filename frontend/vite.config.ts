import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// `npm run build` writes exactly three files into the gateway's site folder: index.html, app.js and
// app.css. Caddy serves them (gateway/Caddyfile); SitePageTest checks there are no hashed chunks.
// `npm run dev` serves the page on :5173 and forwards API calls to the gateway on :8080
// (`docker compose up`), so the browser still sees one origin and no CORS bean is needed.
const gateway = 'http://localhost:8080';

export default defineConfig({
  plugins: [react()],
  build: {
    outDir: '../gateway/site',
    emptyOutDir: true,
    cssCodeSplit: false,
    modulePreload: false,
    assetsInlineLimit: 100_000_000,
    rollupOptions: {
      output: {
        entryFileNames: 'app.js',
        assetFileNames: 'app.[ext]',
        inlineDynamicImports: true,
      },
    },
  },
  server: {
    proxy: {
      '/api': gateway,
      '/health': gateway,
      '/docs': gateway,
    },
  },
});

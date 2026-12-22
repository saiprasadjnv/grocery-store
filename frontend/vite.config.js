import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';

// For local development, set SITE_URL to the deployed site (the SiteUrl output of the stack) so
// that /api and /config.json are served by the real backend:  SITE_URL=https://dxxxx.cloudfront.net npm run dev
const site = process.env.SITE_URL;
const page = (file) => fileURLToPath(new URL(file, import.meta.url));

export default defineConfig({
  plugins: [vue()],
  build: {
    // Two separate pages: the shop at / and the admin screens at /admin. The shop's page does
    // not include or link to the admin code.
    rollupOptions: { input: { shop: page('./index.html'), admin: page('./admin/index.html') } },
  },
  server: site
    ? { proxy: { '/api': { target: site, changeOrigin: true }, '/config.json': { target: site, changeOrigin: true } } }
    : {},
  test: { environment: 'jsdom' },
});

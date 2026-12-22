import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';

// For local development, set SITE_URL to the deployed site (the SiteUrl output of the stack) so
// that /api and /config.json are served by the real backend:  SITE_URL=https://dxxxx.cloudfront.net npm run dev
const site = process.env.SITE_URL;

export default defineConfig({
  plugins: [vue()],
  server: site
    ? { proxy: { '/api': { target: site, changeOrigin: true }, '/config.json': { target: site, changeOrigin: true } } }
    : {},
  test: { environment: 'jsdom' },
});

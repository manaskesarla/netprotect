import { defineConfig } from 'vite';

export default defineConfig({
  // Relative paths, so the same build works in a browser and inside the Android app.
  base: './',
  // Old phones may have an old system WebView.
  build: { target: 'es2019', chunkSizeWarningLimit: 800 },
});

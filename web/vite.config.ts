import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// Dev server proxies API/WS calls to the Kotlin extension's unified Ktor
// server (default port 8082). In production the SPA is served by that same
// server, so all URLs are same-origin relative.
export default defineConfig({
  plugins: [react()],
  base: './',
  server: {
    port: 5173,
    proxy: {
      '/ws': { target: 'ws://localhost:8082', ws: true },
      '/api': 'http://localhost:8082',
      '/textures': 'http://localhost:8082',
      // Fonds de conteneur et icônes que le pack du serveur redéfinit : sans ces deux routes, Vite
      // rendait sa page d'accueil à la place et l'aperçu de dev perdait le fond de tout menu repeint.
      '/vanilla-textures': 'http://localhost:8082',
      '/item-textures': 'http://localhost:8082',
      '/assets': 'http://localhost:8082',
      '/gui-config.js': 'http://localhost:8082',
    },
  },
  build: {
    outDir: 'dist',
    sourcemap: false,
    target: 'es2022',
  },
})

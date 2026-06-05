import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  base: '/oceanbase-migrator/',
  plugins: [vue()],
  server: {
    port: 5175,
    proxy: {
      '/oceanbase-migrator/api': {
        target: 'http://localhost:8080',
        changeOrigin: true
      }
    }
  }
})

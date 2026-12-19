import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './tests/patient',
  outputDir: '../.superpowers/patient-test-results',
  workers: 1, timeout: 60000,
  use: { baseURL: 'http://127.0.0.1:5319', channel: process.env.PLAYWRIGHT_CHANNEL || 'msedge',
    timezoneId:'Asia/Shanghai', viewport:{ width:1366, height:768 }, screenshot:'only-on-failure' },
  webServer: { command: 'npm run dev -- --host 127.0.0.1 --port 5319 --strictPort',
    url: 'http://127.0.0.1:5319', timeout:120000 }
})

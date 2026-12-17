import { defineConfig } from '@playwright/test'
import { resolve } from 'node:path'

const artifacts = resolve(process.env.HEALBO_E2E_ARTIFACTS ?? '../.superpowers/login-upgrade-regression')

export default defineConfig({
  testDir: './tests/e2e/login-upgrade',
  outputDir: resolve(artifacts, 'results'),
  workers: 2,
  retries: 0,
  timeout: 60_000,
  expect: { timeout: 8_000 },
  reporter: [
    ['list'],
    ['html', { outputFolder: resolve(artifacts, 'html'), open: 'never' }],
    ['json', { outputFile: resolve(artifacts, 'execution.json') }]
  ],
  use: {
    baseURL: process.env.PLAYWRIGHT_BASE_URL ?? 'http://127.0.0.1:15173',
    channel: 'chrome',
    viewport: { width: 1440, height: 1000 },
    timezoneId: 'Asia/Shanghai',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: 'retain-on-failure'
  }
})

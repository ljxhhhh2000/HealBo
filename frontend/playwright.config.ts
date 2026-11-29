import { defineConfig } from '@playwright/test'
import { fileURLToPath } from 'node:url'

const baseURL = process.env.PLAYWRIGHT_BASE_URL ?? 'http://localhost:5173'
const repositoryRoot = fileURLToPath(new URL('..', import.meta.url))
const browserChannel = process.env.PLAYWRIGHT_CHANNEL as 'chrome' | 'msedge' | undefined

export default defineConfig({
  testDir: './tests/e2e',
  outputDir: '../.superpowers/sdd/2026-11-24-healbo-booking/task-7-playwright-artifacts',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 120_000,
  expect: {
    timeout: 15_000
  },
  reporter: 'list',
  use: {
    baseURL,
    headless: true,
    viewport: { width: 1440, height: 1000 },
    timezoneId: 'Asia/Shanghai',
    channel: browserChannel,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure'
  },
  webServer: {
    command: 'docker compose -f infra/docker-compose.yml up -d --build',
    cwd: repositoryRoot,
    url: baseURL,
    reuseExistingServer: true,
    timeout: 120_000
  }
})

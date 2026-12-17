[CmdletBinding()]
param(
    [ValidateSet('All', 'Fast', 'Timing', 'Restart')]
    [string]$Phase = 'All',
    [switch]$UseCachedImages,
    [int]$WebPort = 15173,
    [int]$ApiPort = 18080
)

$ErrorActionPreference = 'Stop'
$repository = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$runId = [Guid]::NewGuid().ToString('N').Substring(0, 10)
$project = "healbo-login-regression-$runId"
$artifacts = Join-Path $repository ".superpowers/login-upgrade-regression/$runId"
$compose = @('compose', '-p', $project, '-f', (Join-Path $repository 'infra/docker-compose.yml'))
$variables = @{
    WEB_PORT = [string]$WebPort
    API_PORT = [string]$ApiPort
    API_BIND_ADDRESS = '127.0.0.1'
    WEB_BIND_ADDRESS = '127.0.0.1'
    AI_BASE_URL = 'http://healbo-mock-model:3000/v1'
    AI_API_KEY = 'local-test-key'
    AI_CHAT_MODEL = 'mock-chat'
    AI_EMBEDDING_MODEL = 'mock-embedding'
    AI_EMBEDDING_DIMENSION = '1536'
    HEALBO_DEMO_SEED_ACCOUNTS = 'true'
    HEALBO_BOOTSTRAP_ADMIN_EMAIL = 'bootstrap@example.invalid'
    HEALBO_BOOTSTRAP_ADMIN_PASSWORD = [Guid]::NewGuid().ToString('N').Substring(0, 8) + 'a1!'
    HEALBO_E2E_ISOLATED = '1'
    HEALBO_E2E_COMPOSE_PROJECT = $project
    HEALBO_E2E_ARTIFACTS = $artifacts
    PLAYWRIGHT_BASE_URL = "http://127.0.0.1:$WebPort"
    PLAYWRIGHT_BROWSERS_PATH = Join-Path $repository '.superpowers/login-regression-browser-cache'
}
$original = @{}
$started = $false
$failed = $false

Push-Location (Join-Path $repository 'frontend')
try {
    foreach ($name in $variables.Keys) {
        $original[$name] = [Environment]::GetEnvironmentVariable($name)
        [Environment]::SetEnvironmentVariable($name, $variables[$name], 'Process')
    }

    & node node_modules/playwright/cli.js install ffmpeg
    if ($LASTEXITCODE -ne 0) { throw 'Could not install the Playwright video dependency' }

    $started = $true
    if ($UseCachedImages) {
        $cached = @(
            'services:'
            '  healbo-api:'
            '    image: healbo-healbo-api:latest'
            '  healbo-web:'
            '    image: healbo-healbo-web:latest'
            '  healbo-mock-model:'
            '    image: healbo-healbo-mock-model:latest'
        ) -join [Environment]::NewLine
        $cached | & docker @compose -f - up -d --no-build --pull never --wait --wait-timeout 240
    } else {
        & docker @compose up -d --build --wait --wait-timeout 240
    }
    if ($LASTEXITCODE -ne 0) { throw 'The isolated Healbo stack did not become ready' }

    $phases = if ($Phase -eq 'All') { @('Fast', 'Timing', 'Restart') } else { @($Phase) }
    foreach ($selected in $phases) {
        $env:HEALBO_E2E_ARTIFACTS = Join-Path $artifacts $selected.ToLowerInvariant()
        $arguments = switch ($selected) {
            'Fast' { @('entry.spec.ts', 'contacts.spec.ts', 'passwords.spec.ts', 'management.spec.ts', 'limits.spec.ts', 'sessions.spec.ts') }
            'Timing' { @('timing.spec.ts', '--workers', '6') }
            'Restart' { @('restart.spec.ts', '--workers', '1') }
        }
        & node node_modules/playwright/cli.js test --config playwright.login-upgrade.config.ts @arguments
        if ($LASTEXITCODE -ne 0) { $failed = $true }
    }
    Write-Output "Playwright reports are under $artifacts"
} finally {
    try {
        if ($started) {
            & docker @compose down --volumes
            if ($LASTEXITCODE -ne 0) { throw "Could not clean up isolated Compose project $project" }
        }
    } finally {
        foreach ($name in $original.Keys) {
            [Environment]::SetEnvironmentVariable($name, $original[$name], 'Process')
        }
        Pop-Location
    }
}
if ($failed) { throw "Login regression failed. See $artifacts" }

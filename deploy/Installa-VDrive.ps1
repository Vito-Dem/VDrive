# Installa o aggiorna il backend VDrive su Docker Desktop per Windows.
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

function New-Secret([int]$Bytes) {
    $data = New-Object byte[] $Bytes
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($data)
    return -join ($data | ForEach-Object { $_.ToString('x2') })
}

function Write-Unix([string]$Path, [string]$Text) {
    $target = Join-Path $PSScriptRoot $Path
    [IO.File]::WriteAllText($target, $Text, (New-Object Text.UTF8Encoding $false))
}

function Protect-File([string]$Path) {
    $target = Join-Path $PSScriptRoot $Path
    & icacls $target /inheritance:r /grant:r "${env:USERNAME}:F" | Out-Null
}

function Read-Secret([string]$Prompt) {
    $secure = Read-Host $Prompt -AsSecureString
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer).Trim() }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}

function Invoke-Compose {
    & docker compose -f compose.yml -f compose.cloudflare.yml @args
    if ($LASTEXITCODE -ne 0) { throw "Comando Docker non riuscito: $args" }
}

Write-Host 'VDrive - installazione del backend' -ForegroundColor Red

& docker info *> $null
if ($LASTEXITCODE -ne 0) {
    throw 'Docker non risponde. Installa e avvia Docker Desktop, poi rilancia questo file.'
}

if (-not (Test-Path '.env')) {
    $token = Read-Secret 'Incolla il token del tunnel Cloudflare'
    if ($token.Length -lt 40) { throw 'Il token sembra incompleto.' }

    $lines = @(
        'VDRIVE_DOMAIN=localhost',
        "POSTGRES_PASSWORD=$(New-Secret 32)",
        "VDRIVE_APP_DB_PASSWORD=$(New-Secret 32)",
        "VDRIVE_JWT_SECRET=$(New-Secret 48)",
        "TUNNEL_TOKEN=$token"
    )
    Write-Unix '.env' (($lines -join "`n") + "`n")
    Protect-File '.env'
}
# Dati per "password dimenticata": si compilano a mano nel file .env.
$envPath = Join-Path $PSScriptRoot '.env'
$envText = [IO.File]::ReadAllText($envPath).TrimEnd()
$mailKeys = 'VDRIVE_PUBLIC_URL', 'VDMAIL_CLIENT_ID', 'VDMAIL_CLIENT_SECRET'
$missing = @($mailKeys | Where-Object { $envText -notmatch "(?m)^$_=" })
if ($missing) {
    $envText = (@($envText) + ($missing | ForEach-Object { "$_=" })) -join "`n"
    Write-Unix '.env' "$envText`n"
}
if (@($mailKeys | Where-Object { $envText -notmatch "(?m)^$_=[^\s]" })) {
    Write-Host 'Password dimenticata non attiva: compila VDRIVE_PUBLIC_URL, VDMAIL_CLIENT_ID e VDMAIL_CLIENT_SECRET in deploy\.env e rilancia.' -ForegroundColor Yellow
}
if (-not (& docker network ls --quiet --filter 'name=^vdmail$')) { throw 'Manca la rete Docker vdmail: avvia prima VdMail, poi rilancia questo file.' }
if (-not (Test-Path 'backup.key')) {
    Write-Unix 'backup.key' ((New-Secret 48) + "`n")
    Protect-File 'backup.key'
}
New-Item -ItemType Directory -Force -Path 'backups' | Out-Null

Invoke-Compose up -d --build

Write-Host 'Attendo che il backend sia pronto...'
$ready = $false
# Finche l'API si avvia il controllo scrive errori: con 'Stop' PowerShell si fermerebbe al primo.
$ErrorActionPreference = 'Continue'
for ($attempt = 0; $attempt -lt 60; $attempt++) {
    & docker compose -f compose.yml -f compose.cloudflare.yml exec -T api python -c "import urllib.request as u; u.urlopen('http://localhost:8000/healthz')" *> $null
    if ($LASTEXITCODE -eq 0) { $ready = $true; break }
    Start-Sleep -Seconds 2
}
$ErrorActionPreference = 'Stop'
if (-not $ready) { throw 'Il backend non si e avviato. Controlla i container in Docker Desktop.' }

Write-Host ''
Write-Host 'Backend attivo.' -ForegroundColor Green
$users = & docker compose -f compose.yml -f compose.cloudflare.yml exec -T api python -m app.cli users
if (-not ($users | Select-String -Pattern '\sadmin\s+attivo')) {
    Write-Host 'Scegli email e password (almeno 10 caratteri) per entrare nel sito e nell app.'
    $name = Read-Host 'Email'
    Invoke-Compose exec api python -m app.cli admin $name
}
Write-Host ''
Write-Host 'IMPORTANTE: copia il file backup.key in un posto sicuro fuori da questo PC.'
Write-Host 'Senza quella chiave non potrai ripristinare i backup.'

<#
.SYNOPSIS
  Arranca Steam Backlog: backend (Spring Boot) y frontend (Angular).

.DESCRIPTION
  Sin parámetros, modo desarrollo: backend en http://127.0.0.1:3000 y frontend con recarga automática en
  http://localhost:4200 (redirige /api al backend). Ctrl+C para los dos.

  Con -Build, compila el frontend y lo sirve el propio backend en http://127.0.0.1:3000.

  Con -Offline, usa el Steam falso (resources/fake-steam): sin red ni clave de API. Se puede combinar con -Build.
  Cuentas de prueba: meowtester, soulsenjoyer, coopsquad, pixelrogue, cozycorner, metroidmaker, privado, nuevo.

.EXAMPLE
  .\dev.ps1
.EXAMPLE
  .\dev.ps1 -Build
.EXAMPLE
  .\dev.ps1 -Offline
#>
param(
  [switch]$Build,
  [switch]$Offline
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$backend = Join-Path $root 'backend'
$frontend = Join-Path $root 'frontend'
$port = 3000

function Fail($msg) {
  Write-Host $msg -ForegroundColor Red
  exit 1
}

# --- Comprobaciones previas ---
foreach ($cmd in 'java', 'npm') {
  if (-not (Get-Command $cmd -ErrorAction SilentlyContinue)) { Fail "No encuentro '$cmd' en el PATH." }
}
$envFile = Join-Path $root '.env'
if (-not $Offline -and (-not (Test-Path $envFile) -or -not (Select-String -Path $envFile -Pattern '^STEAM_API_KEY=\S' -Quiet))) {
  Fail 'Falta STEAM_API_KEY. Copia .env.example a .env y rellénala, o usa -Offline para el Steam falso.'
}
if (-not (Test-Path (Join-Path $frontend 'node_modules'))) {
  Write-Host 'Instalando dependencias del frontend...' -ForegroundColor Cyan
  Push-Location $frontend
  try { npm ci; if ($LASTEXITCODE) { Fail 'npm ci ha fallado.' } } finally { Pop-Location }
}

function Test-Port($p) {
  $client = New-Object System.Net.Sockets.TcpClient
  try { $client.Connect('127.0.0.1', $p); return $true } catch { return $false } finally { $client.Dispose() }
}
if (Test-Port $port) { Fail "El puerto $port ya está en uso. ¿Hay otra copia del backend en marcha?" }
# Sin modo offline los datos van a MySQL (en offline, a una base en memoria). Solo se comprueba la de por defecto.
$customDb = (Test-Path $envFile) -and (Select-String -Path $envFile -Pattern '^DB_URL=' -Quiet)
if (-not $Offline -and -not $customDb -and -not (Test-Port 3306)) {
  Fail 'MySQL no responde en localhost:3306. Arranca el servicio de MySQL o usa -Offline.'
}

# Termina un proceso y todos sus hijos (mvnw y npm lanzan java y node por debajo).
function Stop-Tree($proc) {
  if ($proc -and -not $proc.HasExited) { & taskkill /PID $proc.Id /T /F 2>&1 | Out-Null }
}

if ($Build) {
  Write-Host 'Compilando el frontend...' -ForegroundColor Cyan
  Push-Location $frontend
  try { npm run build; if ($LASTEXITCODE) { Fail 'El build del frontend ha fallado.' } } finally { Pop-Location }
}

$procs = @()
try {
  $runArgs = @('-q', 'spring-boot:run')
  if ($Offline) {
    Write-Host 'Arrancando backend en modo offline (Steam falso)...' -ForegroundColor Cyan
    $runArgs += '"-Dspring-boot.run.profiles=offline"' # entre comillas para que cmd no parta el argumento
  } else {
    Write-Host 'Arrancando backend...' -ForegroundColor Cyan
  }
  $procs += Start-Process -FilePath (Join-Path $backend 'mvnw.cmd') -ArgumentList $runArgs `
    -WorkingDirectory $backend -NoNewWindow -PassThru

  # Espera a que el backend escuche antes de abrir el frontend, para que las primeras llamadas a /api no fallen.
  while (-not (Test-Port $port)) {
    if ($procs[0].HasExited) { Fail 'El backend se ha parado al arrancar. Revisa los mensajes de arriba.' }
    Start-Sleep -Milliseconds 500
  }

  if ($Build) {
    Write-Host "`nListo: http://127.0.0.1:$port  (Ctrl+C para parar)`n" -ForegroundColor Green
  } else {
    Write-Host 'Arrancando frontend...' -ForegroundColor Cyan
    $procs += Start-Process -FilePath 'npm.cmd' -ArgumentList 'start' -WorkingDirectory $frontend -NoNewWindow -PassThru
    Write-Host "`nFrontend: http://localhost:4200   Backend: http://127.0.0.1:$port  (Ctrl+C para parar)`n" -ForegroundColor Green
  }

  # Si cualquiera de los dos se cae, se para todo.
  while (-not ($procs | Where-Object HasExited)) { Start-Sleep -Milliseconds 500 }
  Write-Host 'Uno de los procesos se ha parado; cerrando el resto.' -ForegroundColor Yellow
} finally {
  $procs | ForEach-Object { Stop-Tree $_ }
}

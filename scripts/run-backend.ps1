$ErrorActionPreference = "Stop"

$envFile = Join-Path $PSScriptRoot ".." ".env"
if (-not (Test-Path $envFile)) {
    Write-Error "No se encontro .env. Copia .env.example a .env y completa los valores."
}

Get-Content $envFile | ForEach-Object {
    if ($_ -match '^\s*([^#][^=]+)=(.*)$') {
        $name = $matches[1].Trim()
        $value = $matches[2].Trim()
        [Environment]::SetEnvironmentVariable($name, $value, "Process")
    }
}

Set-Location (Join-Path $PSScriptRoot "..")
./mvnw spring-boot:run

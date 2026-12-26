$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$ts = "$env:ProgramFiles\Tailscale\tailscale.exe"
$state = & $ts status --json | ConvertFrom-Json
$dns = $state.Self.DNSName.TrimEnd('.')
if ($state.BackendState -ne 'Running' -or $dns -ne (Get-Content .\server.txt -Raw).Trim()) {
    throw 'Запускайте на REDMI. Проверьте подключение Tailscale и имя устройства.'
}
$base = Join-Path $env:LOCALAPPDATA 'MindTrace-Server'
New-Item -ItemType Directory -Force $base | Out-Null
$settings = Join-Path $base 'server.env'
if (!(Test-Path $settings)) {
    if (Test-Path '.\provider.lock') {
        $password = Read-Host 'Введите код переноса из REDMI-code.txt' -AsSecureString
        $code = [Net.NetworkCredential]::new('', $password).Password.Trim()
        try {
            $secret = Get-Content '.\provider.lock' -Raw | ConvertTo-SecureString -Key ([Convert]::FromBase64String($code))
            $raw = [Net.NetworkCredential]::new('', $secret).Password
        } catch { throw 'Проверьте код переноса.' }
    } else {
        $shell = New-Object -ComObject Shell.Application
        $downloads = $shell.Namespace('shell:Downloads').Self.Path
        $source = Join-Path $downloads 'MindTrace-LLM.env'
        if (!(Test-Path $source)) { throw 'Требуется файл конфигурации MindTrace-LLM.env в загрузках.' }
        $raw = Get-Content -LiteralPath $source -Raw
    }
    $lines = @($raw -split '[\r\n]+' | Where-Object { $_ -match '^LLM_(MODEL|API_KEY|ENDPOINT|TIMEOUT_SECONDS)=.+' })
    foreach ($name in 'LLM_MODEL','LLM_ENDPOINT','LLM_API_KEY') {
        if (!($lines -match "^$name=.+")) { throw "Не задано $name" }
    }
    if (!($lines -match '^LLM_ENDPOINT=https://api\.openai\.com/')) { throw 'Проверьте адрес LLM.' }
    $timeout = 60
    foreach ($line in $lines) {
        if ($line -match '^LLM_TIMEOUT_SECONDS=(\d+)$') { $timeout = [int]$Matches[1] }
    }
    $lines += "AI_TIMEOUT_SECONDS=$($timeout+5)"
    $lines += "DB_PASSWORD=$([guid]::NewGuid().ToString('N'))"
    $lines += "JWT_SECRET=$([guid]::NewGuid().ToString('N'))$([guid]::NewGuid().ToString('N'))"
    $lines += 'APP_BIND=127.0.0.1'
    $lines | Set-Content "$settings.tmp" -Encoding ascii
    Move-Item -LiteralPath "$settings.tmp" -Destination $settings
    if ($source) { Move-Item -LiteralPath $source -Destination (Join-Path $base 'provider.env') -Force }
}
$docker = "$env:ProgramFiles\Docker\Docker\resources\bin\docker.exe"
if (!(Test-Path $docker)) {
    Write-Host 'Установка Docker Desktop. Подтвердите запрос Windows.'
    winget install --id Docker.DockerDesktop --exact --source winget
    if (!(Test-Path $docker)) { throw 'Завершите установку Docker Desktop и повторите запуск.' }
}
$env:Path = "$(Split-Path $docker);$env:Path"
& $docker desktop start --timeout 180
if ($LASTEXITCODE) { throw 'Откройте Docker Desktop, завершите настройку WSL 2, при необходимости перезагрузитесь и повторите запуск.' }
$compose = @('--context','desktop-linux','compose','--project-name','mindtrace-redmi','--env-file',$settings,'-f','compose.yaml')
& $docker @compose config --quiet
if ($LASTEXITCODE) { throw 'Проверьте Docker Compose и настройки.' }
Write-Host 'Первый запуск загружает зависимости и модель Whisper. Оставьте окно открытым.'
& $docker @compose up -d --build --wait --wait-timeout 900
if ($LASTEXITCODE) {
    & $docker @compose ps -a
    throw 'Ошибка запуска сервисов. Повторите запуск после устранения ошибки.'
}
if ((Invoke-RestMethod 'http://127.0.0.1:8080/health' -TimeoutSec 15).status -ne 'UP') { throw 'API не готов.' }
$config = & $ts serve status --json | ConvertFrom-Json
if ($LASTEXITCODE) { throw 'Проверьте Tailscale Serve.' }
$key = "${dns}:443"
if ($config.AllowFunnel.$key) { throw 'Отключите публичный Funnel.' }
if ($config.TCP.'443') {
    if ($config.Web.$key.Handlers.'/'.Proxy -ne 'http://127.0.0.1:8080') { throw 'HTTPS занят другим сервисом.' }
} else {
    & $ts serve --bg 8080
    if ($LASTEXITCODE) { throw 'Не удалось включить Serve.' }
}
Write-Host "ГОТОВО. Проверьте с другого устройства https://$dns/health" -ForegroundColor Green
Write-Host 'Подключите питание и оставьте окно открытым. Пока оно открыто, автоматический сон отключён. Закрытие крышки может усыпить ноутбук.'
Add-Type -Namespace MindTrace -Name Awake -MemberDefinition '[System.Runtime.InteropServices.DllImport("kernel32.dll")] public static extern uint SetThreadExecutionState(uint flags);'
[void][MindTrace.Awake]::SetThreadExecutionState(2147483649)
try { Read-Host 'Enter завершит удержание от сна. Сервисы останутся запущенными' }
finally { [void][MindTrace.Awake]::SetThreadExecutionState(2147483648) }

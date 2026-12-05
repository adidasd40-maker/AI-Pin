# Установка DS Пин на телефон, если MIUI не даёт ставить из adb
# (INSTALL_FAILED_USER_RESTRICTED). Скрипт сам ничего не выключает,
# только подсказывает, что нужно разрешить на телефоне.

$ErrorActionPreference = "Stop"
$adb = "E:\Android\Sdk\platform-tools\adb.exe"
$apk = Join-Path $PSScriptRoot "..\DS-Pin-1.1.apk"
$apk = (Resolve-Path $apk).Path

$device = (& $adb devices) -split "`n" | Where-Object { $_ -match "\sdevice$" } | Select-Object -First 1
if (-not $device) { Write-Host "Телефон не подключён (нужен USB с отладкой)." -ForegroundColor Red; exit 1 }
$dev = ($device -split "\s+")[0]

Write-Host "Устройство: $dev"
Write-Host "Пробую установить $apk ..."

$out = & $adb -s $dev install -r $apk 2>&1
if ($out -match "Success") { Write-Host "Установлено." -ForegroundColor Green; exit 0 }

if ($out -match "USER_RESTRICTED|USER_CANCELED|INSTALL_FAILED_INSTALLER_DISABLED") {
    Write-Host ""
    Write-Host "MIUI блокирует установку с компьютера. На телефоне сделайте три шага:" -ForegroundColor Yellow
    Write-Host "  1. Настройки → Конфиденциальность → Особые разрешения → Установка неизвестных приложений:"
    Write-Host "     разрешить установку из «Проводника» и из «Split APKs Installer»."
    Write-Host "  2. Там же отключите «Проверка при установке» (MIUI security)."
    Write-Host "  3. Вернитесь к компьютеру — скрипт попробует снова."
    Write-Host ""
    Write-Host "Если включён отладочный режим MIUI («USB-отладка (безопасность)»),"
    Write-Host "установка через adb требует подтверждения на экране телефона — подтвердите его."
    exit 2
}

Write-Host $out
exit 3

# Stentor broker'ını ön planda başlatır; bağlantılar bu pencerede görünür. Ctrl+C ile durur.
# Kullanım (depo kökünden):  powershell -ExecutionPolicy Bypass -File scripts\start_broker.ps1

$root = Split-Path $PSScriptRoot -Parent
Set-Location $root  # yapılandırmadaki göreli yollar (certs/, broker/) depo köküne göredir

foreach ($file in "certs/ca.crt", "certs/server.crt", "certs/server.key", "broker/passwd", "broker/acl") {
    if (-not (Test-Path $file)) {
        Write-Host "Eksik: $file  ->  önce scripts\make_certs.ps1 ve scripts\make_credentials.ps1 çalıştır."
        exit 1
    }
}
& "C:\Program Files\mosquitto\mosquitto.exe" -c broker/mosquitto.conf

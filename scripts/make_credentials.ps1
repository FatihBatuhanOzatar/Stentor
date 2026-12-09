# Stentor: MQTT kullanıcıları için şifreleri hazırlar.
#  1) .env yoksa her kullanıcıya rastgele, güçlü bir şifre üretip .env'e yazar (varsayılan şifre yok).
#  2) .env'deki şifrelerden broker/passwd dosyasını üretir. Broker şifreleri düz metin değil, hash olarak saklar.
# .env ve broker/passwd git'e girmez. Kullanım (depo kökünden):
#   powershell -ExecutionPolicy Bypass -File scripts\make_credentials.ps1

$root = Split-Path $PSScriptRoot -Parent
$envFile = Join-Path $root ".env"
$passwdFile = Join-Path $root "broker\passwd"
$mosquittoPasswd = "C:\Program Files\mosquitto\mosquitto_passwd.exe"

# MQTT kullanıcı adı → .env anahtarı
$users = [ordered]@{
    "hub"    = "STENTOR_HUB_PASSWORD"
    "alarm"  = "STENTOR_ALARM_PASSWORD"
    "phone1" = "STENTOR_PHONE1_PASSWORD"
}

function New-RandomPassword {
    # Kriptografik rastgele 18 bayt → 24 karakter (yalnızca harf/rakam).
    $bytes = New-Object byte[] 18
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    return ([Convert]::ToBase64String($bytes) -replace '[+/=]', 'x')
}

if (-not (Test-Path $envFile)) {
    $lines = @(
        "# Stentor yerel sırlar. GIT'E GİRMEZ. Şablon: .env.example",
        "STENTOR_BROKER_HOST=127.0.0.1",
        "STENTOR_BROKER_PORT=8883",
        "STENTOR_CA_FILE=certs/ca.crt")
    foreach ($key in $users.Values) { $lines += "$key=$(New-RandomPassword)" }
    Set-Content -Path $envFile -Encoding ascii -Value $lines
    Write-Host ".env oluşturuldu (rastgele şifrelerle)."
} else {
    Write-Host ".env zaten var; içindeki şifreler kullanılacak."
}

# .env'i oku: ANAHTAR=DEĞER satırları
$values = @{}
foreach ($line in Get-Content $envFile) {
    if ($line -match '^\s*([A-Z0-9_]+)\s*=\s*(.+?)\s*$') { $values[$Matches[1]] = $Matches[2] }
}

# broker/passwd'u baştan üret: ilk kullanıcı -c ile dosyayı oluşturur, diğerleri eklenir
if (Test-Path $passwdFile) { Remove-Item $passwdFile }
$first = $true
foreach ($user in $users.Keys) {
    $password = $values[$users[$user]]
    if (-not $password) { throw ".env içinde $($users[$user]) yok." }
    if ($first) { & $mosquittoPasswd -c -b $passwdFile $user $password } else { & $mosquittoPasswd -b $passwdFile $user $password }
    if ($LASTEXITCODE -ne 0) { throw "mosquitto_passwd başarısız ($user)" }
    $first = $false
}
Write-Host "broker/passwd üretildi: $($users.Keys -join ', ')"

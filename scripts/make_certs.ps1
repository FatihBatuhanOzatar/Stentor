# Stentor: projenin sertifika otoritesini (CA) ve broker'ın sunucu sertifikasını üretir.
# Çıktılar certs/ klasörüne gider; bu klasör git'e girmez. ca.key bu bilgisayardan asla çıkmamalı.
# Kullanım (depo kökünden):  powershell -ExecutionPolicy Bypass -File scripts\make_certs.ps1

$root = Split-Path $PSScriptRoot -Parent
$out = Join-Path $root "certs"

function Invoke-OpenSsl {
    # openssl'i çalıştırır; başarısız olursa betiği durdurur.
    & openssl @args
    if ($LASTEXITCODE -ne 0) { throw "openssl başarısız: $args" }
}

if (Test-Path (Join-Path $out "ca.key")) {
    Write-Host "certs/ zaten var. Yeniden üretmek için klasörü silip tekrar çalıştır."
    exit 0
}
New-Item -ItemType Directory -Force $out | Out-Null
Push-Location $out
try {
    # 1) CA: kendi kendini imzalayan kök sertifika. Yalnızca başka sertifika imzalayabilir.
    Invoke-OpenSsl req -x509 -newkey rsa:2048 -nodes -days 825 `
        -keyout ca.key -out ca.crt -subj "/CN=Stentor Local CA" `
        -addext "basicConstraints=critical,CA:TRUE" `
        -addext "keyUsage=critical,keyCertSign,cRLSign"

    # 2) Broker'ın anahtarı ve imza isteği (CSR)
    Invoke-OpenSsl req -newkey rsa:2048 -nodes -keyout server.key -out server.csr -subj "/CN=stentor-hub"

    # 3) CA, sunucu sertifikasını imzalar.
    #    SAN: telefon IP'den bağımsız olarak "stentor-hub" adını doğrular; PC'deki testler localhost/127.0.0.1 kullanır.
    Set-Content -Path server.ext -Encoding ascii -Value @(
        "subjectAltName=DNS:stentor-hub,DNS:localhost,IP:127.0.0.1",
        "basicConstraints=CA:FALSE",
        "keyUsage=critical,digitalSignature,keyEncipherment",
        "extendedKeyUsage=serverAuth")
    Invoke-OpenSsl x509 -req -in server.csr -CA ca.crt -CAkey ca.key -CAcreateserial `
        -days 825 -out server.crt -extfile server.ext
    Remove-Item server.csr, server.ext

    # 4) Kontrol: sunucu sertifikası projenin CA'sına zincirleniyor mu?
    Invoke-OpenSsl verify -CAfile ca.crt server.crt
    Write-Host "Tamam: certs/ca.crt (telefona gidecek, gizli değil), certs/server.crt, certs/server.key, certs/ca.key (GİZLİ)"
} finally {
    Pop-Location
}

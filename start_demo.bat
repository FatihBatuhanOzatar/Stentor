@echo off
rem Stentor: starts the broker, the hub and the central alarm simulator, each in its own window,
rem then opens the dashboard. Double-click this file. Close the windows to stop everything.
chcp 65001 >nul
cd /d "%~dp0"

netstat -ano | findstr /r /c:":8883 .*LISTENING" >nul
if errorlevel 1 (
    start "Stentor broker" powershell -NoExit -ExecutionPolicy Bypass -File scripts\start_broker.ps1
    timeout /t 2 /nobreak >nul
) else (
    echo Broker zaten calisiyor.
)

netstat -ano | findstr /r /c:"127.0.0.1:8080 .*LISTENING" >nul
if errorlevel 1 (
    start "Stentor hub" cmd /k python -m hub
    timeout /t 3 /nobreak >nul
) else (
    echo Hub zaten calisiyor.
)

start "Stentor ALARM  (a = baslat, k = kapat, t = test sesi)" cmd /k python -m sim.central_alarm
start "" http://127.0.0.1:8080

echo.
echo Telefona yazilacak adres (Wi-Fi):
powershell -NoProfile -Command "(Get-NetIPAddress -AddressFamily IPv4 -InterfaceAlias 'Wi-Fi*' -ErrorAction SilentlyContinue).IPAddress"
echo USB ile baglaniyorsan: 127.0.0.1  (once: adb reverse tcp:8883 tcp:8883)
echo.
echo Bu pencereyi kapatabilirsin.
pause >nul

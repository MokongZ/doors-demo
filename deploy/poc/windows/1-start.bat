@echo off
rem ============================================================================
rem  Step 1 - check environment, then start the service (FOREGROUND).
rem  Keep this window open. Ctrl+C or closing the window stops the service.
rem  No daemon / no Windows service is installed: nothing keeps running after.
rem
rem  Only needed when the service runs on THIS machine. For a split deployment
rem  (service on another host) you do not start it here -- see 0-prepare-scripts.bat.
rem
rem  Design note: the pre-flight script is ADVISORY, never a hard blocker.
rem  A broken checker must not be able to stop the deployment -- if PowerShell
rem  cannot even parse it, we say so and carry on (the service itself will still
rem  fail loudly on a truly bad database setting).
rem ============================================================================
setlocal
rem scripts live in windows\ ; the package root is one level up
set ROOT=%~dp0..
cd /d "%ROOT%"

rem ---- optional first argument: h2 -> embedded file database, zero install ----
rem   Usage: 1-start.bat         PostgreSQL (conf\application.yml)
rem          1-start.bat h2      embedded H2  (conf\application-h2.yml)
rem   H2 is a Java library already bundled in the jar -- nothing to install here.
set CONF=conf\application.yml
if /i "%~1"=="h2" set CONF=conf\application-h2.yml
echo        config: %CONF%

set PF=%~dp0tools\preflight.ps1

if not exist "%PF%" (
  echo [WARN] windows\tools\preflight.ps1 missing - skipping pre-flight checks.
  goto :launch
)

rem ---- syntax pre-check with PowerShell's own parser (same idea as sync_scripts.ps1) ----
powershell -NoProfile -Command "$e=$null; [void][System.Management.Automation.Language.Parser]::ParseFile('%PF%',[ref]$null,[ref]$e); if($e.Count){ $e | ForEach-Object { Write-Host ('[FAIL] preflight.ps1 syntax: ' + $_.Message) }; exit 1 }" >nul 2>&1
if errorlevel 1 (
  echo [WARN] preflight.ps1 failed the syntax check - skipping pre-flight checks.
  echo        ^(run it by hand to see details: powershell -File "%PF%"^)
  goto :launch
)

powershell -NoProfile -ExecutionPolicy Bypass -File "%PF%" -Root "%ROOT%" -Conf "%CONF%"
if errorlevel 1 (
  echo.
  echo [WARN] pre-flight checks did NOT pass ^(see the FAIL lines above^).
  echo        The service will most likely fail to start.
  echo        Press Ctrl+C to abort, or any other key to try starting anyway.
  pause >nul
)

:launch
echo.
echo   page : http://127.0.0.1:8090
echo   stop : Ctrl+C
echo.
java -Deda.network.keep-socks-proxy=false -jar "%ROOT%\app\eda.jar" --spring.config.additional-location=file:./%CONF%

echo.
echo [stopped] service exited.
pause

@echo off
rem ============================================================================
rem  Step 3 - show how many rows of each data category were actually stored.
rem  Reads from the service (local or remote, per conf\doors-env.bat).
rem  The pretty report needs PowerShell; if it is unavailable we still print the
rem  raw JSON, so this step can never leave you empty-handed.
rem ============================================================================
setlocal
set ROOT=%~dp0..
cd /d "%ROOT%"
call "%ROOT%\conf\doors-env.bat" >nul 2>&1
call "%~dp0tools\read-config.bat"

set RP=%~dp0tools\report.ps1
if exist "%RP%" (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%RP%" -BaseUrl "%EDA_SERVICE_URL%"
  if not errorlevel 1 goto :raw
  echo.
  echo [WARN] report.ps1 did not run - falling back to raw JSON.
) else (
  echo [WARN] windows\tools\report.ps1 missing - falling back to raw JSON.
)

:raw
echo.
echo ==== raw JSON from %EDA_SERVICE_URL% ====
echo -- stats (five data categories) --
curl -s %EDA_SERVICE_URL%/api/doors/stats
echo.
echo -- snapshots --
curl -s "%EDA_SERVICE_URL%/api/doors/snapshots?limit=5"
echo.
echo -- modules --
curl -s %EDA_SERVICE_URL%/api/doors/modules
echo.
echo -- baselines --
curl -s %EDA_SERVICE_URL%/api/doors/baselines
echo.
echo -- views --
curl -s %EDA_SERVICE_URL%/api/doors/views
echo.
pause

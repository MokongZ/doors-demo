@echo off
rem ============================================================================
rem  Step 2 - export the WHOLE database with local DXL scripts and upload it.
rem
rem  Requires the scripts to exist in work\dxl -- either extracted by 1-start.bat
rem  (service on this machine) or by 0-prepare-scripts.bat (service elsewhere).
rem  Uploads to http://<EDA_SERVICE_HOST>:<%server.port%>  -- the host comes from
rem  conf\doors-env.bat, the port is read from conf\application.yml.
rem
rem  Note: this step is Windows-only by nature. DOORS 9.6 exposes no DXL engine on
rem  Linux/macOS, so whole-database extraction always runs on a Windows host.
rem ============================================================================
setlocal
set ROOT=%~dp0..
cd /d "%ROOT%"
call "%ROOT%\conf\doors-env.bat"
if errorlevel 1 ( echo [FAIL] cannot load conf\doors-env.bat & pause & exit /b 1 )

set DXLDIR=%ROOT%\work\dxl

if not exist "%DXLDIR%\run.bat" (
  echo [FAIL] DXL scripts not found: %DXLDIR%
  echo        Run 1-start.bat ^(service on this machine^) or 0-prepare-scripts.bat first.
  pause & exit /b 1
)
if not defined EDA_DOORS_EXE (
  echo [FAIL] EDA_DOORS_EXE is not set. Edit conf\doors-env.bat.
  pause & exit /b 1
)
if "%EDA_DOORS_USER%"=="CHANGE_ME" (
  echo [FAIL] EDA_DOORS_USER still CHANGE_ME. Edit conf\doors-env.bat.
  pause & exit /b 1
)
call "%~dp0tools\read-config.bat"

echo ==== exporting whole database ====
echo   doors.exe : %EDA_DOORS_EXE%
echo   user      : %EDA_DOORS_USER%
echo   scripts   : %DXLDIR%
echo   upload to : %EDA_SERVICE_URL%/api/drop
echo.

cd /d "%DXLDIR%"
del /q scope_list.txt scope_result.txt metadata.json part_*.txt export_generated.dxl 2>nul
if exist "snapshot_db" rmdir /s /q "snapshot_db"
if exist "snapshot_db.zip" del /q "snapshot_db.zip"

echo [1/5] enumerate modules ...
call run.bat enumerate_scope.dxl nopause scope_list.txt
if not exist "scope_list.txt" ( echo [FAIL] ENUMERATE_FAILED & pause & exit /b 1 )

echo.
echo [2/5] generate per-module export script ...
powershell -NoProfile -ExecutionPolicy Bypass -File "%DXLDIR%\gen_export_scope.ps1" -OutDir "%DXLDIR%"
if not exist "export_generated.dxl" ( echo [FAIL] GENERATE_FAILED & pause & exit /b 1 )

echo.
echo [3/5] export (slow step, be patient) ...
call run.bat export_generated.dxl nopause
if not exist "metadata.json" ( echo [FAIL] EXPORT_FAILED & pause & exit /b 1 )

echo.
echo ---- metadata.json ----
type metadata.json
echo.
echo ---- modules that FAILED (if any) ----
powershell -NoProfile -Command "if (Test-Path .\scope_result.txt) { Get-Content .\scope_result.txt | Select-String 'FAIL' | ForEach-Object { $_.Line } }"

echo.
echo [4/5] package ...
md snapshot_db 2>nul
copy /y metadata.json snapshot_db\ >nul
copy /y part_*.txt    snapshot_db\ >nul
powershell -NoProfile -Command "Compress-Archive -Path '.\snapshot_db' -DestinationPath '.\snapshot_db.zip' -Force"
if not exist "snapshot_db.zip" ( echo [FAIL] PACKAGE_FAILED & pause & exit /b 1 )

echo.
echo [5/5] upload to %EDA_SERVICE_URL% ...
curl -sS -X POST -F "file=@snapshot_db.zip" %EDA_SERVICE_URL%/api/drop
echo.
echo.
echo [OK] finished. Now run 3-report.bat ^(or linux/report.sh on the service host^).
pause

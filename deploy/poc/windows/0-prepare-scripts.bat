@echo off
rem ============================================================================
rem  Step 0 (OPTIONAL) - extract the DXL scripts on THIS machine.
rem
rem  Run this ONLY when the service runs on ANOTHER host (e.g. the service is on a
rem  Linux box and DOORS is here). When the service runs on this same machine,
rem  1-start.bat already extracts the scripts -- skip this step.
rem
rem  Why it is needed: the .dxl scripts ship inside the jar and must be rendered
rem  with THIS machine's path before doors.exe can use them. Same jar, no extra
rem  download, no re-implementation in batch/PowerShell.
rem ============================================================================
setlocal
set ROOT=%~dp0..
cd /d "%ROOT%"
call "%ROOT%\conf\doors-env.bat"

set DXL=%ROOT%\work\dxl
if not exist "%ROOT%\app\eda.jar" (
  echo [FAIL] app\eda.jar not found.
  pause & exit /b 1
)

echo Extracting DXL scripts to: %DXL%
java -jar "%ROOT%\app\eda.jar" --eda.dxl.extract-only=true --eda.dxl.dir="%DXL%"
if errorlevel 1 ( echo [FAIL] extraction failed & pause & exit /b 1 )

echo.
echo [OK] scripts ready in %DXL%
echo      Next: run 2-export.bat  (it uploads to %EDA_SERVICE_URL%)
pause

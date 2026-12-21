@echo off
rem ============================================================================
rem run.bat - one-click DXL runner  (v5, fully unattended)
rem ----------------------------------------------------------------------------
rem usage:  run.bat <script.dxl> [pause] [resultFile]
rem   default          -> NON-interactive, never blocks (used by the automation agent)
rem   "pause"          -> wait for a keypress at the end (manual inspection only)
rem   3rd arg          -> expected single-file artifact name (when it differs from <script>.txt)
rem                       e.g. run.bat enumerate_scope.dxl nopause scope_list.txt
rem
rem BUGFIX: the artifact used to be derived as "<script>.txt".  enumerate_scope.dxl
rem   actually writes scope_list.txt, so run.bat reported "FAILED: no output produced"
rem   and dropped an .FAILED.txt marker even on success (misleading log).
rem
rem KEY POINT - why this is not simply "doors.exe -b script.dxl":
rem   DOORS 9.6 does NOT exit after running a -b script.  It leaves its window
rem   open and waits for a human to close it, which hangs any unattended run
rem   (measured: artifacts are written in ~2s, yet doors.exe keeps running).
rem   So we launch it detached (run_dxl.ps1), poll for the completion signal,
rem   then close THAT process: WM_CLOSE first, Kill as fallback.  We never kill
rem   by image name, so somebody else's DOORS session is never touched.
rem
rem completion signal:
rem   <name>.txt      -> classic single-output script
rem   metadata.json   -> snapshot-contract script (export_snapshot.dxl; written LAST)
rem ============================================================================
setlocal

rem ===== DOORS config comes from the environment =====
rem   Why: hardcoded credentials/paths are wrong on every other machine, and they
rem   leak into the repo. 1-initialize.ps1 loads conf\doors-env.bat and exports
rem   these three variables; we fail LOUDLY when they are missing instead of
rem   silently using a default that cannot work.
if not defined EDA_DOORS_EXE      ( echo [ERROR] EDA_DOORS_EXE is not set  ^(see conf\doors-env.bat^) & goto :done )
if not defined EDA_DOORS_USER     ( echo [ERROR] EDA_DOORS_USER is not set ^(see conf\doors-env.bat^) & goto :done )
if not defined EDA_DOORS_PASSWORD ( echo [ERROR] EDA_DOORS_PASSWORD is not set ^(see conf\doors-env.bat^) & goto :done )
set DOORS_EXE=%EDA_DOORS_EXE%
set DOORS_USER=%EDA_DOORS_USER%
set DOORS_PASSWORD=%EDA_DOORS_PASSWORD%
rem ====================================================

set WANT_PAUSE=%~2

rem expected artifact: 3rd arg wins, else "<script>.txt"
set RESULT=%~dp0%~n1.txt
if not "%~3"=="" set RESULT=%~dp0%~3

if "%~1"=="" (
  echo usage: run.bat ^<script.dxl^> [pause]
  echo   example: run.bat export_snapshot.dxl
  goto :done
)
if not exist "%DOORS_EXE%" (
  echo [ERROR] doors.exe not found: %DOORS_EXE%
  goto :done
)
if not exist "%~dp0%~1" (
  echo [ERROR] script not found: %~dp0%~1
  goto :done
)

set FAILED=%~dp0%~n1.FAILED.txt
set META=%~dp0metadata.json

rem ---- 1) clean stale artifacts (so "file exists" is a reliable signal) ----
rem   NOTE: clean ALL parts, not just part_0.  The snapshot fingerprint hashes EVERY
rem   file in the directory, so a leftover part_N from an earlier (larger) export
rem   would make identical content look like a different snapshot.
if exist "%RESULT%"        ( del /f /q "%RESULT%"        & echo [EDA] removed stale: %~nx3 )
if exist "%META%"          ( del /f /q "%META%"          & echo [EDA] removed stale: metadata.json )
if exist "%~dp0part_*.txt" ( del /f /q "%~dp0part_*.txt" & echo [EDA] removed stale: part_*.txt )
if exist "%FAILED%" del /f /q "%FAILED%" >nul 2>&1

rem ---- 2) run unattended (launch + wait for signal + close DOORS) ----
echo [EDA] running %~1 ...
echo.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0run_dxl.ps1" ^
  -DoorsExe "%DOORS_EXE%" -User "%DOORS_USER%" -Password "%DOORS_PASSWORD%" ^
  -Script "%~dp0%~1" -Artifact1 "%RESULT%" -Artifact2 "%META%" -TimeoutSeconds 600
echo.
echo [EDA] DOORS closed (exit=%ERRORLEVEL%).
echo.

rem ---- 3) report ----
if exist "%RESULT%" (
  echo ======== %~n1.txt ========
  type "%RESULT%"
  echo ======== end ========
  echo [EDA] SUCCESS: single-file output.
  goto :done
)
if exist "%META%" (
  echo ======== metadata.json ========
  type "%META%"
  echo ======== end ========
  if exist "%PART%" (
    echo ======== part_0.txt ========
    type "%PART%"
    echo ======== end ========
  )
  echo [EDA] SUCCESS: snapshot contract output.
  goto :done
)
echo [EDA] FAILED: no output produced (neither "%RESULT%" nor metadata.json)
echo [EDA]   - file never created     -^> COMPILE error (was a modal dialog; now auto-closed)
echo [EDA]   - file created but EMPTY -^> runtime crash before close^(out^)
> "%FAILED%" echo FAILED at %DATE% %TIME% : no output for %~n1
echo [EDA] failure marker written: %~n1.FAILED.txt

:done
if /i "%WANT_PAUSE%"=="pause" pause

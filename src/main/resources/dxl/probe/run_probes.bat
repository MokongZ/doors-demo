@echo off
rem ============================================================================
rem run_probes.bat - DXL capability diagnostic ladder (self-downloading)
rem ----------------------------------------------------------------------------
rem Each .dxl verifies EXACTLY ONE construct.
rem Why: DXL compiles the whole script before running it. A syntax error means the
rem script does nothing at all and only the GUI/console would show why, which is
rem invisible from cmd. So we isolate one construct per file.
rem Verdict: no <name>.txt = compile failed (or runtime crash before close(out)).
rem
rem Runs fully unattended: run.bat delegates to run_dxl.ps1, which launches
rem doors.exe detached, waits for the completion signal, then closes THAT process
rem (doors.exe never exits on its own in 9.6). No keypress is ever required.
rem usage: run_probes.bat [macHost]      (default 127.0.0.1)
rem ============================================================================
setlocal enabledelayedexpansion
set MAC=127.0.0.1
if not "%~1"=="" set MAC=%~1
set BASE=http://%MAC%:8090/dxl
cd /d C:\eda\dxl

echo [PROBES] source: %BASE%/probe
rem drop stale generations so the ladder only contains current probes
del /q p*_*.dxl 2>nul
curl -s -O %BASE%/run.bat
curl -s -O %BASE%/run_dxl.ps1
for %%P in (p01_min_write p02_read_loop p03_if_else p04_parent p05_attrnames p06_attrvalue_dynamic p07_modified p08_outlinks p09_inlinks p10_views p11_scope_counts p90_baseline_iter p91_baseline_meta p92_baseline_dotname p93_view_fn p94_view_cols p95_view_load_cols p96_currentview p97_scan_ac p97_scan_demo2b p97_scan_engine p97_scan_links p97_scan_m1 p97_scan_m2) do curl -s -O %BASE%/probe/%%P.dxl
echo [PROBES] downloaded %DATE% %TIME%

set START=%TIME%
for %%P in (p01_min_write p02_read_loop p03_if_else p04_parent p05_attrnames p06_attrvalue_dynamic p07_modified p08_outlinks p09_inlinks p10_views p11_scope_counts p90_baseline_iter p91_baseline_meta p92_baseline_dotname p93_view_fn p94_view_cols p95_view_load_cols p96_currentview p97_scan_ac p97_scan_demo2b p97_scan_engine p97_scan_links p97_scan_m1 p97_scan_m2) do call :one %%P
echo.
echo [PROBES] started %START%  finished %TIME%
tasklist /FI "IMAGENAME eq doors.exe" | find /I "doors.exe" >nul && echo [PROBES] LINGERING doors.exe FOUND || echo [PROBES] no lingering doors.exe
echo [PROBES] all done
goto :eof

:one
echo.
echo ########## %1 ##########
if exist %1.txt del /q %1.txt
call "%~dp0run.bat" %1.dxl
if exist %1.txt (
  echo ---- %1.txt ----
  type %1.txt
  echo ---- end ----
) else (
  echo [NO OUTPUT] %1 -- compile failed or runtime crash
)
goto :eof

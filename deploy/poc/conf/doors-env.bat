@echo off
rem ============================================================================
rem  conf\doors-env.bat - DOORS-side settings, read by cmd (windows\*.bat)
rem ----------------------------------------------------------------------------
rem  WHAT BELONGS HERE (and what does NOT)
rem
rem    HERE : things only the WINDOWS export step needs
rem             doors.exe path, DOORS account, and (for a split deployment)
rem             which machine the service runs on
rem
rem    ELSEWHERE : /NOT/ here -- the service port, the PostgreSQL connection, the
rem                DXL directory and the feature switches. Those live in
rem                conf\application.yml, which the service reads AND the export /
rem                report scripts parse (for the port). Keeping a second copy
rem                here is exactly how "changed one, forgot the other" happens.
rem
rem  This file is pure ASCII on purpose: cmd.exe would garble non-ASCII comments.
rem  Keep it that way, and keep CRLF line endings.
rem ============================================================================

rem ---- DOORS client [REQUIRED] ----
rem  Full path of doors.exe ON THIS MACHINE. Wherever DOORS is installed, put it
rem  here -- no DXL script needs editing.
set EDA_DOORS_EXE=C:\Program Files\IBM\Rational\DOORS\9.6\bin\doors.exe

rem ---- DOORS account [REQUIRED] ----
rem  A DOORS user allowed to READ the database in batch (-b) mode.
set EDA_DOORS_USER=CHANGE_ME
set EDA_DOORS_PASSWORD=CHANGE_ME

rem ---- where the SERVICE runs [only relevant for a split deployment] ----
rem  Host only -- NO port. The port is read from conf\application.yml (server.port)
rem  so it is defined in exactly one place.
rem     127.0.0.1    the service runs on THIS machine (default)
rem     <ip/host>    the service runs elsewhere, e.g. 127.0.0.1
set EDA_SERVICE_HOST=127.0.0.1

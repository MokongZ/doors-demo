@echo off
rem ============================================================================
rem  read-config.bat - derive the service base URL from conf\application.yml
rem ----------------------------------------------------------------------------
rem  Called with `call` from 2-export.bat and 3-report.bat. Sets:
rem      EDA_PORT          <- application.yml  server.port
rem      EDA_SERVICE_URL   <- http://%EDA_SERVICE_HOST%:%EDA_PORT%
rem
rem  EDA_SERVICE_HOST is expected to be set already (conf\doors-env.bat);
rem  it falls back to 127.0.0.1.
rem
rem  Why parse the YAML rather than duplicate the port here: a port defined in two
rem  files will eventually disagree, and the symptom (scripts talking to a dead
rem  port while the service listens on another) is confusing on site.
rem
rem  Kept deliberately simple + hard fallback: there is no way to execute cmd.exe
rem  on the build host, so this cannot be covered by the automated checks.
rem ============================================================================

set EDA_PORT=
for /f "usebackq tokens=2" %%p in (`findstr /r /c:"^  port:" "%ROOT%\conf\application.yml"`) do (
  if not defined EDA_PORT set EDA_PORT=%%p
)
if not defined EDA_PORT set EDA_PORT=8090
set EDA_PORT=%EDA_PORT: =%

if not defined EDA_SERVICE_HOST set EDA_SERVICE_HOST=127.0.0.1
set EDA_SERVICE_URL=http://%EDA_SERVICE_HOST%:%EDA_PORT%

@echo off
setlocal
cd /d C:\eda\dxl

del /q part_0.txt metadata.json 2>nul
curl -s -O http://127.0.0.1:8090/dxl/run.bat
curl -s -O http://127.0.0.1:8090/dxl/export_snapshot.dxl

echo ########## run v4 ##########
call "%~dp0run.bat" export_snapshot.dxl nopause

echo ########## package + push ##########
if not exist snapshot_manual md snapshot_manual
copy /y metadata.json snapshot_manual\ >nul
copy /y part_0.txt snapshot_manual\ >nul
if exist snapshot_manual.zip del /q snapshot_manual.zip
powershell -NoProfile -Command "Compress-Archive -Path .\snapshot_manual -DestinationPath .\snapshot_manual.zip -Force"
curl -sS -X POST -F "file=@snapshot_manual.zip" http://127.0.0.1:8090/api/drop
echo.

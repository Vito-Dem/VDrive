@echo off
rem Crea l'amministratore la prima volta; dopo, ne reimposta la password.
cd /d "%~dp0"
set /p "VDRIVE_USER=Nome utente dell'amministratore: "
docker compose -f compose.yml -f compose.cloudflare.yml exec api python -m app.cli admin "%VDRIVE_USER%"
pause

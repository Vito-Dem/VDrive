@echo off
cd /d "%~dp0"
docker compose -f compose.yml -f compose.cloudflare.yml exec -T api python -m app.cli pair-code
pause

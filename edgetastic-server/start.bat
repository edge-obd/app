@echo off
cd /d "%~dp0"
if not exist ".venv\Scripts\python.exe" (
    echo First start: making a place for the Python parts and fetching them.
    py -3 -m venv .venv || goto bad
    ".venv\Scripts\python.exe" -m pip install -r requirements.txt || goto bad
)
".venv\Scripts\python.exe" -m edgetastic
exit /b
:bad
rmdir /s /q .venv 2>nul
echo That did not work. Python 3.11 or newer from python.org is needed, and the internet for the first start.
pause

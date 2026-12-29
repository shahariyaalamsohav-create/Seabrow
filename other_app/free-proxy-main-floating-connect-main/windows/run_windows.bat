@echo off
title SRA for Windows
cd /d "%~dp0"

where python >nul 2>nul
if errorlevel 1 (
    echo Python 3.10+ is required. Download it from https://www.python.org/downloads/
    pause
    exit /b 1
)

if not exist ".venv" (
    echo Creating virtual environment...
    python -m venv .venv
)

call ".venv\Scripts\activate.bat"
echo Installing / checking dependencies...
pip install -q -r requirements.txt

echo Starting SRA for Windows...
python sra_windows_app.py
pause

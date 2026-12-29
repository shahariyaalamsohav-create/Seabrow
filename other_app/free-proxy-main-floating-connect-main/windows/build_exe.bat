@echo off
title Build SRA-Windows.exe
cd /d "%~dp0"

where python >nul 2>nul
if errorlevel 1 (
    echo Python 3.10+ is required. Download it from https://www.python.org/downloads/
    pause
    exit /b 1
)

if not exist ".venv" (
    python -m venv .venv
)

call ".venv\Scripts\activate.bat"
pip install -q -r requirements.txt

echo Building standalone SRA-Windows.exe ...
pyinstaller --noconfirm --clean --onefile --windowed --name "SRA-Windows" sra_windows_app.py

if exist "dist\SRA-Windows.exe" (
    echo.
    echo SUCCESS! Your executable is ready at: dist\SRA-Windows.exe
) else (
    echo.
    echo Build failed. Check the messages above.
)
pause

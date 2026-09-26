@echo off
rem Double-click to set up the car connected to this laptop.
rem Runs "car.sh install" in Git Bash: checks the car, asks, installs the
rem gear + drive mode card. See USER.md.
cd /d "%~dp0"
set "GITBASH=%ProgramFiles%\Git\bin\bash.exe"
if not exist "%GITBASH%" (
    echo Git for Windows is missing. Install it from https://git-scm.com/download/win
    pause
    exit /b 1
)
"%GITBASH%" car.sh install %*
echo.
pause

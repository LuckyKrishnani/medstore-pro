@echo off
REM ============================================================
REM  MedStore Pro — Auto-Backup Setup (Run as Administrator)
REM  Registers a Windows Task Scheduler job that runs
REM  backup.bat every day at 11:00 PM automatically.
REM  Only needs to be run ONCE on the Server PC.
REM ============================================================
setlocal

set "TASK_NAME=MedStorePro_DailyBackup"
set "BACKUP_BAT=%~dp0backup.bat"
set "BACKUP_TIME=23:00"

echo ============================================================
echo   MedStore Pro — Daily Auto-Backup Setup
echo ============================================================
echo.
echo   This will create a Windows Task Scheduler job:
echo     Name    : %TASK_NAME%
echo     Runs    : Every day at %BACKUP_TIME% (11:00 PM)
echo     Script  : %BACKUP_BAT%
echo.
echo   Requirements:
echo     - Run this script as ADMINISTRATOR
echo     - MySQL must be installed on this PC
echo.

REM ── Check admin ───────────────────────────────────────────────────
net session >nul 2>&1
if errorlevel 1 (
    echo  ERROR: This script must be run as Administrator.
    echo  Right-click this file and choose "Run as administrator".
    echo.
    pause
    exit /b 1
)

REM ── Check backup.bat exists ───────────────────────────────────────
if not exist "%BACKUP_BAT%" (
    echo  ERROR: backup.bat not found at:
    echo    %BACKUP_BAT%
    pause
    exit /b 1
)

REM ── Delete old task if it exists ─────────────────────────────────
schtasks /query /tn "%TASK_NAME%" >nul 2>&1
if not errorlevel 1 (
    echo  Removing existing task...
    schtasks /delete /tn "%TASK_NAME%" /f >nul 2>&1
)

REM ── Register the task ─────────────────────────────────────────────
echo  Registering scheduled task...

schtasks /create ^
    /tn "%TASK_NAME%" ^
    /tr "cmd /c \"%BACKUP_BAT%\"" ^
    /sc DAILY ^
    /st %BACKUP_TIME% ^
    /ru SYSTEM ^
    /rl HIGHEST ^
    /f

if errorlevel 1 (
    echo.
    echo  ERROR: Could not create scheduled task.
    echo  Make sure you are running as Administrator.
    pause
    exit /b 1
)

echo.
echo ============================================================
echo   SUCCESS — Auto-Backup Scheduled!
echo ============================================================
echo.
echo   Your database will be backed up every day at 11:00 PM.
echo   Backups are saved to:
echo     %~dp0..\backups\
echo.
echo   The last 30 daily backups are kept automatically.
echo.
echo   To verify the task was created:
echo     Open Task Scheduler → Task Scheduler Library
echo     Look for: %TASK_NAME%
echo.
echo   To run a backup RIGHT NOW to test it:
echo     Double-click:  installer\backup.bat
echo.
pause
endlocal

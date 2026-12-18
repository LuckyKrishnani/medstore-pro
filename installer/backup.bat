@echo off
REM ============================================================
REM  MedStore Pro — Database Backup
REM
REM  1. Dumps MySQL → backups\medstore_YYYY-MM-DD_HH-MM.sql
REM  2. Auto-copies to USB drive   (if backup.dest.usb=true)
REM  3. Auto-copies to Google Drive (if backup.dest.googledrive=true)
REM  4. Auto-copies to OneDrive    (if backup.dest.onedrive=true)
REM  5. Copies to any custom path  (backup.extra.dest=D:\MyFolder)
REM
REM  Run manually or via Windows Task Scheduler (setup-auto-backup.bat)
REM  Keeps the last 30 local backups; older ones are deleted.
REM ============================================================
setlocal enabledelayedexpansion

REM ── Paths ─────────────────────────────────────────────────────────
set "APP_DIR=%~dp0.."
set "BACKUP_DIR=%APP_DIR%\backups"
set "CONFIG_FILE=%APP_DIR%\config\app.properties"
set "LOG_FILE=%APP_DIR%\logs\backup.log"
set "KEEP_BACKUPS=30"

REM ── Read all settings from app.properties ─────────────────────────
set "DB_HOST=localhost"
set "DB_PORT=3306"
set "DB_NAME=medstore"
set "DB_USER=root"
set "DB_PASS="
set "DEST_USB=true"
set "DEST_GDRIVE=true"
set "DEST_ONEDRIVE=true"
set "DEST_EXTRA="

if exist "%CONFIG_FILE%" (
    for /f "usebackq tokens=1,* delims==" %%a in ("%CONFIG_FILE%") do (
        set "KEY=%%a"
        set "VAL=%%b"
        if "!KEY!"=="db.host"              set "DB_HOST=!VAL!"
        if "!KEY!"=="db.port"              set "DB_PORT=!VAL!"
        if "!KEY!"=="db.name"              set "DB_NAME=!VAL!"
        if "!KEY!"=="db.user"              set "DB_USER=!VAL!"
        if "!KEY!"=="db.password"          set "DB_PASS=!VAL!"
        if "!KEY!"=="backup.dest.usb"      set "DEST_USB=!VAL!"
        if "!KEY!"=="backup.dest.googledrive" set "DEST_GDRIVE=!VAL!"
        if "!KEY!"=="backup.dest.onedrive" set "DEST_ONEDRIVE=!VAL!"
        if "!KEY!"=="backup.extra.dest"    set "DEST_EXTRA=!VAL!"
    )
)

REM ── Timestamp (locale-safe via wmic) ──────────────────────────────
set "DT="
for /f "tokens=2 delims==" %%I in ('wmic os get localdatetime /value 2^>nul') do set "DT=%%I"
if "!DT!"=="" (
    set "DT=%DATE:~10,4%%DATE:~4,2%%DATE:~7,2%_%TIME:~0,2%%TIME:~3,2%"
    set "DT=!DT: =0!"
)
set "TIMESTAMP=!DT:~0,4!-!DT:~4,2!-!DT:~6,2!_!DT:~8,2!-!DT:~10,2!"

REM ── Create folders ─────────────────────────────────────────────────
if not exist "%BACKUP_DIR%" mkdir "%BACKUP_DIR%"
if not exist "%APP_DIR%\logs" mkdir "%APP_DIR%\logs"

echo. >> "%LOG_FILE%"
echo ======================================== >> "%LOG_FILE%"
echo [%TIMESTAMP%] Backup started >> "%LOG_FILE%"

REM ── Find mysqldump ─────────────────────────────────────────────────
set "MYSQLDUMP="
where mysqldump >nul 2>&1
if not errorlevel 1 ( set "MYSQLDUMP=mysqldump" & goto :dump_found )

for %%V in (8.4 8.3 8.2 8.1 8.0 5.7) do (
    if exist "C:\Program Files\MySQL\MySQL Server %%V\bin\mysqldump.exe" (
        set "MYSQLDUMP=C:\Program Files\MySQL\MySQL Server %%V\bin\mysqldump.exe"
        goto :dump_found
    )
)
if exist "C:\xampp\mysql\bin\mysqldump.exe" (
    set "MYSQLDUMP=C:\xampp\mysql\bin\mysqldump.exe" & goto :dump_found )
if exist "C:\wamp64\bin\mysql\mysql8.0\bin\mysqldump.exe" (
    set "MYSQLDUMP=C:\wamp64\bin\mysql\mysql8.0\bin\mysqldump.exe" & goto :dump_found )

echo [%TIMESTAMP%] ERROR: mysqldump not found >> "%LOG_FILE%"
echo  ERROR: mysqldump.exe not found. Make sure MySQL is installed.
exit /b 1

:dump_found
set "BACKUP_FILE=%BACKUP_DIR%\medstore_%TIMESTAMP%.sql"
echo [%TIMESTAMP%] Running mysqldump → %BACKUP_FILE% >> "%LOG_FILE%"

REM ── Run mysqldump ─────────────────────────────────────────────────
if "!DB_PASS!"=="" (
    "!MYSQLDUMP!" -h !DB_HOST! -P !DB_PORT! -u !DB_USER! ^
        --single-transaction --routines --triggers --add-drop-table ^
        !DB_NAME! > "!BACKUP_FILE!" 2>> "%LOG_FILE%"
) else (
    "!MYSQLDUMP!" -h !DB_HOST! -P !DB_PORT! -u !DB_USER! -p!DB_PASS! ^
        --single-transaction --routines --triggers --add-drop-table ^
        !DB_NAME! > "!BACKUP_FILE!" 2>> "%LOG_FILE%"
)

if errorlevel 1 (
    echo [%TIMESTAMP%] ERROR: mysqldump failed >> "%LOG_FILE%"
    if exist "!BACKUP_FILE!" del "!BACKUP_FILE!" >nul 2>&1
    echo  BACKUP FAILED. Check logs\backup.log
    exit /b 1
)

REM ── Verify file is not empty ────────────────────────────────────────
set "FSIZE=0"
for %%F in ("!BACKUP_FILE!") do set "FSIZE=%%~zF"
if !FSIZE! LSS 2000 (
    echo [%TIMESTAMP%] ERROR: backup file too small (!FSIZE! bytes^) >> "%LOG_FILE%"
    del "!BACKUP_FILE!" >nul 2>&1
    echo  BACKUP FAILED — empty file (wrong credentials or empty DB?)
    exit /b 1
)

echo [%TIMESTAMP%] Local backup OK  ^(!FSIZE! bytes^) >> "%LOG_FILE%"
echo  Local backup: medstore_%TIMESTAMP%.sql  (!FSIZE! bytes)

REM ── Rotate: keep only latest KEEP_BACKUPS local files ───────────────
set "COUNT=0"
for /f "delims=" %%F in ('dir /b /o-d "%BACKUP_DIR%\medstore_*.sql" 2^>nul') do (
    set /a COUNT+=1
    if !COUNT! GTR %KEEP_BACKUPS% (
        del "%BACKUP_DIR%\%%F" >nul 2>&1
        echo [%TIMESTAMP%] Rotated: %%F >> "%LOG_FILE%"
    )
)

REM ==================================================================
REM  AUTO-COPY TO USB DRIVE
REM ==================================================================
if /i "!DEST_USB!"=="true" (
    echo.
    echo  Checking for USB drive...
    set "USB_DRIVE="
    for /f "skip=1 tokens=1" %%D in ('wmic logicaldisk where "drivetype=2" get deviceid 2^>nul') do (
        if not "%%D"=="" if "!USB_DRIVE!"=="" set "USB_DRIVE=%%D"
    )
    if "!USB_DRIVE!"=="" (
        echo  No USB drive connected — skipping USB copy.
        echo [%TIMESTAMP%] USB: no drive connected >> "%LOG_FILE%"
    ) else (
        set "USB_BACKUP_DIR=!USB_DRIVE!\MedStore_Backups"
        if not exist "!USB_BACKUP_DIR!" mkdir "!USB_BACKUP_DIR!" >nul 2>&1
        copy /y "!BACKUP_FILE!" "!USB_BACKUP_DIR!\" >nul 2>&1
        if errorlevel 1 (
            echo  USB copy FAILED ^(drive may be read-only^).
            echo [%TIMESTAMP%] USB: copy FAILED to !USB_BACKUP_DIR! >> "%LOG_FILE%"
        ) else (
            echo  Copied to USB: !USB_DRIVE!\MedStore_Backups\medstore_%TIMESTAMP%.sql
            echo [%TIMESTAMP%] USB: copied to !USB_BACKUP_DIR! >> "%LOG_FILE%"
            REM Rotate USB copies — keep last 30
            set "UCNT=0"
            for /f "delims=" %%F in ('dir /b /o-d "!USB_BACKUP_DIR!\medstore_*.sql" 2^>nul') do (
                set /a UCNT+=1
                if !UCNT! GTR %KEEP_BACKUPS% del "!USB_BACKUP_DIR!\%%F" >nul 2>&1
            )
        )
    )
)

REM ==================================================================
REM  AUTO-COPY TO GOOGLE DRIVE
REM ==================================================================
if /i "!DEST_GDRIVE!"=="true" (
    echo.
    echo  Checking for Google Drive...
    set "GDRIVE_DIR="

    REM Check Google Drive FS (new version) mount point via registry
    for /f "tokens=2*" %%a in (
        'reg query "HKCU\Software\Google\DriveFS" /v "MountPoint" 2^>nul'
    ) do set "GDRIVE_DIR=%%b\My Drive"

    REM Fallback: common folder locations
    if "!GDRIVE_DIR!"=="" if exist "%USERPROFILE%\Google Drive\My Drive" set "GDRIVE_DIR=%USERPROFILE%\Google Drive\My Drive"
    if "!GDRIVE_DIR!"=="" if exist "%USERPROFILE%\Google Drive"          set "GDRIVE_DIR=%USERPROFILE%\Google Drive"
    if "!GDRIVE_DIR!"=="" if exist "%USERPROFILE%\My Drive"              set "GDRIVE_DIR=%USERPROFILE%\My Drive"

    if "!GDRIVE_DIR!"=="" (
        echo  Google Drive not found — skipping.
        echo [%TIMESTAMP%] GDrive: not found >> "%LOG_FILE%"
    ) else (
        set "GD_BACKUP_DIR=!GDRIVE_DIR!\MedStore_Backups"
        if not exist "!GD_BACKUP_DIR!" mkdir "!GD_BACKUP_DIR!" >nul 2>&1
        copy /y "!BACKUP_FILE!" "!GD_BACKUP_DIR!\" >nul 2>&1
        if errorlevel 1 (
            echo  Google Drive copy FAILED.
            echo [%TIMESTAMP%] GDrive: copy FAILED to !GD_BACKUP_DIR! >> "%LOG_FILE%"
        ) else (
            echo  Copied to Google Drive: MedStore_Backups\medstore_%TIMESTAMP%.sql
            echo [%TIMESTAMP%] GDrive: copied to !GD_BACKUP_DIR! >> "%LOG_FILE%"
            REM Rotate — keep last 30
            set "GCNT=0"
            for /f "delims=" %%F in ('dir /b /o-d "!GD_BACKUP_DIR!\medstore_*.sql" 2^>nul') do (
                set /a GCNT+=1
                if !GCNT! GTR %KEEP_BACKUPS% del "!GD_BACKUP_DIR!\%%F" >nul 2>&1
            )
        )
    )
)

REM ==================================================================
REM  AUTO-COPY TO ONEDRIVE
REM ==================================================================
if /i "!DEST_ONEDRIVE!"=="true" (
    echo.
    echo  Checking for OneDrive...
    set "OD_DIR="

    REM Read from registry (most reliable)
    for /f "tokens=2*" %%a in (
        'reg query "HKCU\Software\Microsoft\OneDrive" /v "UserFolder" 2^>nul'
    ) do set "OD_DIR=%%b"

    REM Fallback: environment variable set by OneDrive client
    if "!OD_DIR!"=="" if defined ONEDRIVE           set "OD_DIR=!ONEDRIVE!"
    if "!OD_DIR!"=="" if exist "%USERPROFILE%\OneDrive"            set "OD_DIR=%USERPROFILE%\OneDrive"
    if "!OD_DIR!"=="" if exist "%USERPROFILE%\OneDrive - Personal" set "OD_DIR=%USERPROFILE%\OneDrive - Personal"

    if "!OD_DIR!"=="" (
        echo  OneDrive not found — skipping.
        echo [%TIMESTAMP%] OneDrive: not found >> "%LOG_FILE%"
    ) else (
        set "OD_BACKUP_DIR=!OD_DIR!\MedStore_Backups"
        if not exist "!OD_BACKUP_DIR!" mkdir "!OD_BACKUP_DIR!" >nul 2>&1
        copy /y "!BACKUP_FILE!" "!OD_BACKUP_DIR!\" >nul 2>&1
        if errorlevel 1 (
            echo  OneDrive copy FAILED.
            echo [%TIMESTAMP%] OneDrive: copy FAILED to !OD_BACKUP_DIR! >> "%LOG_FILE%"
        ) else (
            echo  Copied to OneDrive: MedStore_Backups\medstore_%TIMESTAMP%.sql
            echo [%TIMESTAMP%] OneDrive: copied to !OD_BACKUP_DIR! >> "%LOG_FILE%"
            REM Rotate — keep last 30
            set "OCNT=0"
            for /f "delims=" %%F in ('dir /b /o-d "!OD_BACKUP_DIR!\medstore_*.sql" 2^>nul') do (
                set /a OCNT+=1
                if !OCNT! GTR %KEEP_BACKUPS% del "!OD_BACKUP_DIR!\%%F" >nul 2>&1
            )
        )
    )
)

REM ==================================================================
REM  COPY TO CUSTOM EXTRA DESTINATION
REM ==================================================================
if not "!DEST_EXTRA!"=="" (
    echo.
    echo  Copying to custom destination: !DEST_EXTRA!
    if not exist "!DEST_EXTRA!" mkdir "!DEST_EXTRA!" >nul 2>&1
    copy /y "!BACKUP_FILE!" "!DEST_EXTRA!\" >nul 2>&1
    if errorlevel 1 (
        echo  Custom destination copy FAILED. Check the path is reachable.
        echo [%TIMESTAMP%] Custom: copy FAILED to !DEST_EXTRA! >> "%LOG_FILE%"
    ) else (
        echo  Copied to: !DEST_EXTRA!
        echo [%TIMESTAMP%] Custom: copied to !DEST_EXTRA! >> "%LOG_FILE%"
    )
)

echo.
echo [%TIMESTAMP%] Backup complete >> "%LOG_FILE%"
echo  ✓ DONE — backup complete.
echo.
exit /b 0

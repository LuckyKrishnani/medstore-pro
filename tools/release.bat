@echo off
rem ======================================================================
rem  MedStore release builder (automatic updates)
rem
rem    tools\release.bat genkey
rem        Once only: makes the release signing key. The private key stays in
rem        %USERPROFILE%\.medstore-release on THIS PC (back it up offline).
rem
rem    tools\release.bat 2.1.0 [minimum-version or -] [rollout or -]
rem        Builds and tests everything at version 2.1.0, signs the app and
rem        writes to dist\releases:
rem            medstore-desktop-2.1.0.jar  +  2.1.0.release.json
rem        and, when jpackage is available, the installer to dist\installer.
rem        Release notes: release-notes\2.1.0-en.txt (required), 2.1.0-ur.txt.
rem        Rollout: branch codes such as BR001 (empty = every branch).
rem
rem  Needs JAVA_HOME = a JDK 21 that has jpackage (for example Eclipse Temurin 21),
rem  Maven on PATH, and for an .exe installer the WiX Toolset.
rem ======================================================================
setlocal
cd /d "%~dp0.."
if "%JAVA_HOME%"=="" ( echo Set JAVA_HOME to a JDK 21 first. & exit /b 1 )
set "JAVA=%JAVA_HOME%\bin\java.exe"

if /i "%~1"=="genkey" (
    call mvn -B -q -pl common install -DskipTests || exit /b 1
    for %%J in (common\target\medstore-common-*.jar) do set "COMMON=%%J"
    "%JAVA%" -cp "%COMMON%" tools\ReleaseTool.java genkey
    exit /b %ERRORLEVEL%
)

set "VER=%~1"
if "%VER%"=="" ( echo Usage: tools\release.bat 2.1.0 [min-version] [rollout]   or   tools\release.bat genkey & exit /b 2 )
set "MIN=%~2"
if "%MIN%"=="" set "MIN=-"
set "ROLLOUT=%~3"
if "%ROLLOUT%"=="" set "ROLLOUT=-"
if not exist "release-notes\%VER%-en.txt" ( echo Write release-notes\%VER%-en.txt first. & exit /b 1 )
set "UR=release-notes\%VER%-ur.txt"
if not exist "%UR%" set "UR=-"
if not exist "launcher\src\main\resources\release-public.key" ( echo No release key yet: run tools\release.bat genkey & exit /b 1 )

echo === Setting version %VER% ===
call mvn -B -q versions:set -DnewVersion=%VER% -DgenerateBackupPoms=false || exit /b 1

echo === Building and testing ===
call mvn -B clean install || exit /b 1

echo === Signing ===
"%JAVA%" -cp "common\target\medstore-common-%VER%.jar" tools\ReleaseTool.java make ^
    desktop\target\medstore-desktop.jar %VER% %MIN% "release-notes\%VER%-en.txt" "%UR%" %ROLLOUT% dist\releases || exit /b 1

if not exist "%JAVA_HOME%\bin\jpackage.exe" (
    echo jpackage not found in %JAVA_HOME% - installer skipped. The update files are ready.
    exit /b 0
)
echo === Installer (launcher + Java runtime + app) ===
if exist dist\staging rmdir /s /q dist\staging
mkdir dist\staging
copy /y launcher\target\medstore-launcher.jar dist\staging\ >nul
copy /y desktop\target\medstore-desktop.jar  dist\staging\ >nul
set "TYPE=exe"
set "WINOPTS=--win-shortcut --win-menu --win-per-user-install --win-dir-chooser"
where candle.exe >nul 2>nul || (set "TYPE=app-image" & set "WINOPTS=")
"%JAVA_HOME%\bin\jpackage.exe" --type %TYPE% --name MedStore --app-version %VER% ^
    --vendor "Darshan Medical Store" --description "MedStore Pro" ^
    --input dist\staging --main-jar medstore-launcher.jar --main-class com.medstore.launcher.Launcher ^
    --java-options "-Xmx256m" --dest dist\installer ^
    %WINOPTS% || exit /b 1
if "%TYPE%"=="app-image" echo WiX not found: made a folder (dist\installer\MedStore) instead of setup.exe.
echo Done. Copy dist\releases\medstore-desktop-%VER%.jar and %VER%.release.json to the server's releases folder.
endlocal

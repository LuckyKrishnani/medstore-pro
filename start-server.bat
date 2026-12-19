@echo off
title MedStore Pro Server (port 8090)
cd /d "%~dp0server"
echo Starting MySQL (if not already running)...
net start MySQL84 >nul 2>&1
netstat -an | find ":3306 " | find "LISTENING" >nul
if errorlevel 1 (
  set "MYSQLD=C:\Program Files\MySQL\MySQL Server 8.4\bin\mysqld.exe"
  if exist "%USERPROFILE%\mysql84\my.ini" (
    start "MySQL" /min "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysqld.exe" --defaults-file="%USERPROFILE%\mysql84\my.ini" --console
  ) else (
    start "MySQL" /min "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysqld.exe" --defaults-file="C:\ProgramData\MySQL\MySQL Server 8.4\my.ini" --console
  )
  echo Waiting for MySQL to start...
  timeout /t 12 /nobreak >nul
)
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
where java >nul 2>&1 || if exist "%LOCALAPPDATA%\MedStore Pro\runtime\bin\java.exe" set "JAVA=%LOCALAPPDATA%\MedStore Pro\runtime\bin\java.exe"
echo Using Java: %JAVA%
echo Server log: %~dp0start-server.log
"%JAVA%" -Dserver.config=server.properties -jar target\medstore-server.jar > "%~dp0start-server.log" 2>&1
echo.
echo Server stopped. Press any key to close.
pause >nul

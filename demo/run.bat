@echo off
title BT JAVA TESTCASE ONLY
cd /d "%~dp0"

echo ============================
echo BUILDING PROJECT...
echo ============================

if not exist bin mkdir bin
if exist sources.txt del /q sources.txt

dir /s /b src\main\java\*.java > sources.txt

javac -encoding UTF-8 -cp "lib/*" -d bin @sources.txt
if %errorlevel% neq 0 (
    echo.
    echo [ERROR] BUILD FAILED
    pause
    exit /b 1
)

echo.
echo ============================
echo RUNNING PROGRAM...
echo ============================

java -cp "bin;lib/*" Main
pause

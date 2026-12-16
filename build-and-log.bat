@echo off
cd /d "%~dp0"
if "%JAVA_HOME%"=="" set "JAVA_HOME=%USERPROFILE%\.jdks\openjdk-22.0.1"
echo Building... please wait (first time takes several minutes)
call gradlew.bat build --console=plain > build-log.txt 2>&1
echo BUILD SCRIPT FINISHED >> build-log.txt

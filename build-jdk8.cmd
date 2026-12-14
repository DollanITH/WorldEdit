@echo off
rem Run Gradle with JDK 8 (Gradle 4.6 / ForgeGradle 2.3 do not support JDK 9+).
rem Usage:  build-jdk8.cmd build -x test
rem         build-jdk8.cmd :worldedit-forge:build
setlocal
set "JAVA_HOME=C:\Program Files\Amazon Corretto\jdk1.8.0_312"
if not exist "%JAVA_HOME%\bin\java.exe" (
  echo [ERROR] JDK 8 not found at %JAVA_HOME%
  exit /b 1
)
call "%~dp0gradlew.bat" %*
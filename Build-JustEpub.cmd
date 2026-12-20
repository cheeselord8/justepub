@echo off
setlocal
pushd "%~dp0" || exit /b 1
rem Prefer a configured toolchain, then try the optional per-user Windows installation.
set "TOOLS=%LOCALAPPDATA%\JustEpubTools"
if not defined JAVA_HOME if exist "%TOOLS%\jdk21\bin\java.exe" set "JAVA_HOME=%TOOLS%\jdk21"
if not defined ANDROID_HOME if exist "%TOOLS%\sdk\platforms\android-37.0\android.jar" set "ANDROID_HOME=%TOOLS%\sdk"
call "%~dp0gradlew.bat" assembleLocal
set "RESULT=%ERRORLEVEL%"
if "%RESULT%"=="0" echo Installable APK saved to "%~dp0app\build\outputs\apk\local\app-local.apk"
popd
exit /b %RESULT%

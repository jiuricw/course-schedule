@echo off
rem Rebuild the Android APK. ASCII only: cmd.exe parses .bat with the OEM codepage.
setlocal

set MOBILE=%~dp0
set JAVA_HOME=C:\Program Files\Java\jdk-20
set ANDROID_HOME=%MOBILE%_sdk
set ANDROID_SDK_ROOT=%MOBILE%_sdk
set GRADLE_USER_HOME=%MOBILE%_gradle-home

if not exist "%JAVA_HOME%\bin\java.exe" (
    echo [ERROR] JDK not found at %JAVA_HOME%
    echo Edit this file and point JAVA_HOME to your JDK folder.
    pause & exit /b 1
)

if not exist "%ANDROID_HOME%\platforms\android-34" (
    echo [ERROR] Android SDK not found at %ANDROID_HOME%
    pause & exit /b 1
)

echo Building release APK...
pushd "%MOBILE%android"
call "%MOBILE%_tools\gradle-8.7\bin\gradle.bat" assembleRelease --no-daemon --console=plain
set RC=%ERRORLEVEL%
popd

if %RC%==0 (
    copy /y "%MOBILE%android\app\build\outputs\apk\release\app-release.apk" "%MOBILE%课程表-v1.0.apk" >nul
    echo.
    echo [OK] APK written to: %MOBILE%课程表-v1.0.apk
) else (
    echo.
    echo [FAIL] Gradle build failed with code %RC%
)

pause

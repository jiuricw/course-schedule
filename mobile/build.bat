@echo off
setlocal
set "MOBILE=%~dp0"
if exist "%MOBILE%_tools\android-studio\jbr\bin\java.exe" set "JAVA_HOME=%MOBILE%_tools\android-studio\jbr"
if exist "%MOBILE%_sdk\platforms\android-34\android.jar" set "ANDROID_HOME=%MOBILE%_sdk"
if exist "%MOBILE%_gradle-home" set "GRADLE_USER_HOME=%MOBILE%_gradle-home"
if exist "%MOBILE%_dl\android" set "ANDROID_USER_HOME=%MOBILE%_dl\android"
set "VARIANT=Debug"
if /i "%~1"=="release" set "VARIANT=Release"
pushd "%MOBILE%android" || exit /b 1
call gradlew.bat --max-workers=3 testDebugUnitTest lintDebug assemble%VARIANT% --console=plain
set "RC=%ERRORLEVEL%"
popd
if not "%RC%"=="0" exit /b %RC%
echo Built %VARIANT% in "%MOBILE%android\app\build\outputs\apk"

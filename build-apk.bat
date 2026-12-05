@echo off
setlocal
echo === VendOS Editor APK Builder ===

if not exist "debug.keystore" (
  echo Generating debug.keystore...
  keytool -genkeypair -v -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
  if errorlevel 1 (
    echo ERROR: keytool failed. Make sure JDK 17+ is installed and on PATH.
    pause
    exit /b 1
  )
)

echo Building debug APK...
gradle :app:assembleDebug --no-daemon
if errorlevel 1 (
  echo ERROR: Gradle build failed. Ensure Gradle 9.3.1, JDK 21, and Android SDK are installed.
  pause
  exit /b 1
)

copy /Y "app\build\outputs\apk\debug\app-debug.apk" "VendOS-Editor.apk" >nul
echo.
echo SUCCESS! APK copied to: %cd%\VendOS-Editor.apk
pause

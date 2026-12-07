@echo off
setlocal
cd /d "%~dp0"
set "ADB=C:\Program Files (x86)\Android\android-sdk\platform-tools\adb.exe"
set "LOG=%~dp0update-phone.log"

echo Checking phone...
"%ADB%" devices -l > "%LOG%" 2>&1
type "%LOG%"
"%ADB%" get-state >nul 2>&1
if errorlevel 1 (
  echo.
  echo Phone not ready. Unlock it, turn on USB debugging, tap Allow, then run this again.
  pause
  exit /b 1
)

rem What Friday did in her last chats, without names or messages
"%ADB%" exec-out run-as com.personal.friday cat files/chat.log > "%~dp0friday-chat.log" 2>nul

echo Building and installing Friday. This can take a few minutes...
call gradlew.bat installDebug --console=plain >> "%LOG%" 2>&1
if errorlevel 1 (
  type "%LOG%"
  echo.
  echo FAILED. Details are in update-phone.log
  pause
  exit /b 1
)

"%ADB%" shell am start -n com.personal.friday/.MainActivity >> "%LOG%" 2>&1
echo.
echo DONE. Friday is updated on your phone.
pause

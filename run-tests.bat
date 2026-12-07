@echo off
setlocal
cd /d "%~dp0"
set "LOG=%~dp0run-tests.log"

echo Testing Friday. The first run can take a few minutes...
call gradlew.bat testDebugUnitTest --console=plain > "%LOG%" 2>&1
if errorlevel 1 (
  type "%LOG%"
  echo.
  echo FAILED. Details are in run-tests.log
  pause
  exit /b 1
)

echo.
echo DONE. All tests passed.
pause

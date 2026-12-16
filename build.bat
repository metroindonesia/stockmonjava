@echo off
cd /d "%~dp0"
echo Building StockMonJava...
call gradlew.bat clean build
if errorlevel 1 (
    echo.
    echo [ERROR] Build gagal!
    pause
    exit /b 1
)
echo.
echo [OK] Build selesai: build\libs\StockMonJava-1.0.0.jar
pause

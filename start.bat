@echo off
cd /d "%~dp0"
set JAR_FILE=build\libs\StockMonJava-1.0.0.jar
if exist "%JAR_FILE%" (
    echo Menjalankan %JAR_FILE% pada http://127.0.0.1:5810 ...
    java -jar "%JAR_FILE%"
) else (
    echo JAR belum ditemukan, menjalankan via gradlew.bat bootRun ...
    call gradlew.bat bootRun
)
pause

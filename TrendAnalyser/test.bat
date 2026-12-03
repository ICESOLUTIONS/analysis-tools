@echo off
rem Compiles and runs the tests (needs a JDK 17+ on PATH). Maven does the same with: mvn test
setlocal
cd /d "%~dp0"
if exist build-test rmdir /s /q build-test
mkdir build-test\classes
dir /s /b src\*.java test\*.java > build-test\sources.txt
javac --release 17 -encoding UTF-8 -d build-test\classes @build-test\sources.txt || exit /b 1
xcopy /e /i /q src build-test\classes >nul || exit /b 1
xcopy /e /i /q /y test build-test\classes >nul || exit /b 1
del /s /q build-test\classes\*.java >nul
java -cp build-test\classes com.icesolutions.tools.trendanalyser.SummaryTest
set status=%errorlevel%
rmdir /s /q build-test
exit /b %status%

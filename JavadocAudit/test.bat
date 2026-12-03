@echo off
rem Compiles and runs the tests (needs a JDK 17+ on PATH)
setlocal
cd /d "%~dp0"
if exist build-test rmdir /s /q build-test
mkdir build-test\classes
dir /s /b src\main\java\*.java src\test\java\*.java > build-test\sources.txt
javac --release 17 -encoding UTF-8 -d build-test\classes @build-test\sources.txt || exit /b 1
xcopy /e /i /q src\main\resources build-test\classes > nul
java -cp build-test\classes javadocaudit.JavadocAuditTest
set status=%errorlevel%
rmdir /s /q build-test
exit /b %status%

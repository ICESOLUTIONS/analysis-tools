@echo off
rem Compiles and runs the tests without Maven (needs a JDK 17+ on PATH). With Maven: mvn test
setlocal
cd /d "%~dp0"
set out=target\test-run
if exist %out% rmdir /s /q %out%
mkdir %out%\classes
dir /s /b src\*.java test\*.java > %out%\sources.txt
javac --release 17 -encoding UTF-8 -d %out%\classes @%out%\sources.txt || exit /b 1
xcopy /e /i /q /y src %out%\classes > nul
del /s /q %out%\classes\*.java > nul
java -cp %out%\classes com.icesolutions.tools.javadocaudit.JavadocAuditTest
set status=%errorlevel%
rmdir /s /q %out%
exit /b %status%

@echo off
rem Builds target\javadoc-audit.jar without Maven (needs a JDK 17+ on PATH). With Maven: mvn package
setlocal
cd /d "%~dp0"
if exist target\classes rmdir /s /q target\classes
mkdir target\classes
dir /s /b src\*.java > target\sources.txt
javac --release 17 -encoding UTF-8 -d target\classes @target\sources.txt || exit /b 1
xcopy /e /i /q /y src target\classes > nul
del /s /q target\classes\*.java > nul
jar --create --file target\javadoc-audit.jar --main-class com.icesolutions.tools.javadocaudit.Main -C target\classes . || exit /b 1
del target\sources.txt
echo Built target\javadoc-audit.jar
echo Run: java -jar target\javadoc-audit.jar C:\path\to\sources --open

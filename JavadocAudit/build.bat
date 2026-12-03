@echo off
rem Builds javadoc-audit.jar (needs a JDK 17+ on PATH)
setlocal
cd /d "%~dp0"
if exist build rmdir /s /q build
mkdir build\classes
dir /s /b src\main\java\*.java > build\sources.txt
javac --release 17 -encoding UTF-8 -d build\classes @build\sources.txt || exit /b 1
xcopy /e /i /q src\main\resources build\classes > nul
jar --create --file javadoc-audit.jar --main-class javadocaudit.Main -C build\classes . || exit /b 1
rmdir /s /q build
echo Built javadoc-audit.jar
echo Run: java -jar javadoc-audit.jar C:\path\to\sources --open

@echo off
rem Builds trend-analyser.jar (needs a JDK 17+ on PATH). Maven does the same with: mvn package
setlocal
cd /d "%~dp0"
if exist build rmdir /s /q build
mkdir build\classes
dir /s /b src\*.java > build\sources.txt
javac --release 17 -encoding UTF-8 -d build\classes @build\sources.txt || exit /b 1
xcopy /e /i /q src build\classes >nul || exit /b 1
del /s /q build\classes\*.java >nul
jar --create --file trend-analyser.jar --main-class com.icesolutions.tools.trendanalyser.Main -C build\classes . || exit /b 1
rmdir /s /q build
echo Built trend-analyser.jar
echo Run: java -jar trend-analyser.jar C:\path\to\trendfolder --open

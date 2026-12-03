@echo off
rem Builds lean-connection-trend-analyser.jar with nothing but a JDK 17+ on PATH. With Maven: mvn package
setlocal
cd /d "%~dp0"
if exist build rmdir /s /q build
mkdir build\classes
dir /s /b src\*.java > build\sources.txt
javac --release 17 -encoding UTF-8 -d build\classes @build\sources.txt || exit /b 1
xcopy /e /i /q /y src build\classes > nul
del /s /q build\classes\*.java > nul
jar --create --file lean-connection-trend-analyser.jar --main-class com.icesolutions.tools.leanconnectiontrendanalyser.Main -C build\classes . || exit /b 1
rmdir /s /q build
echo Built lean-connection-trend-analyser.jar
echo Run: java -jar lean-connection-trend-analyser.jar C:\path\to\trendfolder --open

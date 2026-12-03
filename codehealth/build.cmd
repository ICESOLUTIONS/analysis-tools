@echo off
rem Builds target\codehealth.jar with only a JDK (17+), no Maven needed.
rem Use "mvnw.cmd package" instead if you also want to run the tests.
setlocal
cd /d "%~dp0"
if exist target\classes rmdir /s /q target\classes
mkdir target\classes || exit /b 1
if exist target\sources.txt del target\sources.txt
for %%f in (src\com\icesolutions\tools\codehealth\*.java) do echo src/com/icesolutions/tools/codehealth/%%~nxf>> target\sources.txt
javac --release 17 -encoding UTF-8 -d target\classes @target\sources.txt || exit /b 1
copy /y src\com\icesolutions\tools\codehealth\*.html target\classes\com\icesolutions\tools\codehealth\ >nul || exit /b 1
jar --create --file target\codehealth.jar --main-class com.icesolutions.tools.codehealth.CodeHealth -C target\classes . || exit /b 1
echo Built target\codehealth.jar

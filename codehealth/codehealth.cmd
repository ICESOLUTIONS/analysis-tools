@echo off
rem Windows launcher: builds the jar on first use (via the Maven Wrapper), then runs it.
rem Usage: codehealth.cmd [options] <file-or-directory>...
setlocal
set "CH_HOME=%~dp0"
if not exist "%CH_HOME%target\codehealth.jar" call :build || exit /b 2
java -jar "%CH_HOME%target\codehealth.jar" %*
exit /b %ERRORLEVEL%

:build
echo Building codehealth (first run only)... 1>&2
call "%CH_HOME%mvnw.cmd" -q -B -f "%CH_HOME%pom.xml" package -DskipTests 1>&2
exit /b %ERRORLEVEL%

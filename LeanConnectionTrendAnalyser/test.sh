#!/bin/sh
# Compiles and runs the tests with nothing but a JDK 17+ on PATH. With Maven: mvn test
set -e
cd "$(dirname "$0")"
rm -rf build-test && mkdir -p build-test
find src test -name '*.java' > build-test/sources.txt
javac --release 17 -encoding UTF-8 -d build-test/classes @build-test/sources.txt
cp -r src/. build-test/classes/ && find build-test/classes -name '*.java' -delete
status=0
java -cp build-test/classes com.icesolutions.tools.leanconnectiontrendanalyser.LeanConnectionTrendAnalyserTest || status=$?
rm -rf build-test
exit $status

#!/bin/sh
# Compiles and runs the tests (needs a JDK 17+ on PATH). Maven does the same with: mvn test
set -e
cd "$(dirname "$0")"
rm -rf build-test && mkdir -p build-test/classes
find src test -name '*.java' > build-test/sources.txt
javac --release 17 -encoding UTF-8 -d build-test/classes @build-test/sources.txt
cp -r src/. test/. build-test/classes/
find build-test/classes -name '*.java' -delete
status=0
java -cp build-test/classes com.icesolutions.tools.trendanalyser.SummaryTest || status=$?
rm -rf build-test
exit $status

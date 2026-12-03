#!/bin/sh
# Compiles and runs the tests (needs a JDK 17+ on PATH)
set -e
cd "$(dirname "$0")"
rm -rf build-test && mkdir -p build-test
find src/main/java src/test/java -name '*.java' > build-test/sources.txt
javac --release 17 -encoding UTF-8 -d build-test/classes @build-test/sources.txt
cp -r src/main/resources/. build-test/classes/
status=0
java -cp build-test/classes javadocaudit.JavadocAuditTest || status=$?
rm -rf build-test
exit $status

#!/bin/sh
# Compiles and runs the tests without Maven (needs a JDK 17+ on PATH). With Maven: mvn test
set -e
cd "$(dirname "$0")"
out=target/test-run
rm -rf "$out" && mkdir -p "$out/classes"
find src test -name '*.java' > "$out/sources.txt"
javac --release 17 -encoding UTF-8 -d "$out/classes" @"$out/sources.txt"
cp -r src/. "$out/classes/"
find "$out/classes" -name '*.java' -delete
status=0
java -cp "$out/classes" com.icesolutions.tools.javadocaudit.JavadocAuditTest || status=$?
rm -rf "$out"
exit $status

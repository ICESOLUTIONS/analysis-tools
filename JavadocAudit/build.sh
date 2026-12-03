#!/bin/sh
# Builds javadoc-audit.jar (needs a JDK 17+ on PATH)
set -e
cd "$(dirname "$0")"
rm -rf build && mkdir -p build/classes
find src/main/java -name '*.java' > build/sources.txt
javac --release 17 -encoding UTF-8 -d build/classes @build/sources.txt
cp -r src/main/resources/. build/classes/
jar --create --file javadoc-audit.jar --main-class javadocaudit.Main -C build/classes .
rm -rf build
echo "Built javadoc-audit.jar"
echo "Run: java -jar javadoc-audit.jar /path/to/sources --open"

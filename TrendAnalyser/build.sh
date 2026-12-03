#!/bin/sh
# Builds trend-analyser.jar (needs a JDK 17+ on PATH). Maven does the same with: mvn package
set -e
cd "$(dirname "$0")"
rm -rf build && mkdir -p build/classes
find src -name '*.java' > build/sources.txt
javac --release 17 -encoding UTF-8 -d build/classes @build/sources.txt
cp -r src/. build/classes/
find build/classes -name '*.java' -delete
jar --create --file trend-analyser.jar --main-class com.icesolutions.tools.trendanalyser.Main -C build/classes .
rm -rf build
echo "Built trend-analyser.jar"
echo "Run: java -jar trend-analyser.jar /path/to/trendfolder --open"

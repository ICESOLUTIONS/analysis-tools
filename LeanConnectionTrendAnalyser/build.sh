#!/bin/sh
# Builds lean-connection-trend-analyser.jar with nothing but a JDK 17+ on PATH. With Maven: mvn package
set -e
cd "$(dirname "$0")"
rm -rf build && mkdir -p build/classes
find src -name '*.java' > build/sources.txt
javac --release 17 -encoding UTF-8 -d build/classes @build/sources.txt
cp -r src/. build/classes/ && find build/classes -name '*.java' -delete
jar --create --file lean-connection-trend-analyser.jar --main-class com.icesolutions.tools.leanconnectiontrendanalyser.Main -C build/classes .
rm -rf build
echo "Built lean-connection-trend-analyser.jar"
echo "Run: java -jar lean-connection-trend-analyser.jar /path/to/trendfolder --open"

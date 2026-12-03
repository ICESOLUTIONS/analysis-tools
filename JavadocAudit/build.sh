#!/bin/sh
# Builds target/javadoc-audit.jar without Maven (needs a JDK 17+ on PATH). With Maven: mvn package
set -e
cd "$(dirname "$0")"
rm -rf target/classes && mkdir -p target/classes
find src -name '*.java' > target/sources.txt
javac --release 17 -encoding UTF-8 -d target/classes @target/sources.txt
cp -r src/. target/classes/
find target/classes -name '*.java' -delete
jar --create --file target/javadoc-audit.jar --main-class com.icesolutions.tools.javadocaudit.Main -C target/classes .
rm target/sources.txt
echo "Built target/javadoc-audit.jar"
echo "Run: java -jar target/javadoc-audit.jar /path/to/sources --open"

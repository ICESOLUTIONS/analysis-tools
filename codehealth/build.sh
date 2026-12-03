#!/usr/bin/env sh
# Builds target/codehealth.jar with only a JDK (17+). Use "mvn package" instead if you want to run the tests.
set -e
cd "$(dirname "$0")"
rm -rf target/classes && mkdir -p target/classes
javac --release 17 -encoding UTF-8 -d target/classes src/com/icesolutions/tools/codehealth/*.java
cp src/com/icesolutions/tools/codehealth/*.html target/classes/com/icesolutions/tools/codehealth/
jar --create --file target/codehealth.jar --main-class com.icesolutions.tools.codehealth.CodeHealth -C target/classes .
echo "Built target/codehealth.jar"

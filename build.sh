#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
J="${JAVA_HOME:?set JAVA_HOME to a JDK 25}/bin"
L="${PAPER_LIBS:?set PAPER_LIBS to the folder of a Paper server that has started once}"
CP=$(find "$L" -name '*.jar' -printf '%p:')
OUT=$(mktemp -d ./build.XXXXXX)
"$J/javac" -proc:none -cp "$CP" -d "$OUT/main" src/main/java/oaks/*.java
"$J/javac" -proc:none -cp "$OUT/main" -d "$OUT/test" src/test/java/oaks/*.java
"$J/java" -ea -cp "$OUT/main:$OUT/test" oaks.RouteTest
cp -r src/main/resources/. "$OUT/main/"
"$J/jar" cf "$OUT/OaksCinematics.jar" -C "$OUT/main" .
echo "$OUT/OaksCinematics.jar"

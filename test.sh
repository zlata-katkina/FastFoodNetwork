#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p target/local-test
if command -v javac >/dev/null; then
  javac -encoding UTF-8 -d target/local-test $(find src/main/java src/test/java -name '*.java')
else
  java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -d target/local-test $(find src/main/java src/test/java -name '*.java')
fi
java -cp target/local-test ffn.UnitTest

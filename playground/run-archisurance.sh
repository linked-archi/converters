#!/bin/bash
# ArchiSurance Case Study → Turtle + TriG
#
# Uses the official ArchiSurance Exchange XML from The Open Group, the canonical
# ArchiMate example (~122 elements, ~178 relationships, 17 views, all layers).
#
# Source: https://www.opengroup.org/xsd/archimate/examples/Case_Studies/Archisurance.xml
# Local copy: archimate/archisurance.xml (update with: ./update-external-models.sh)
#
# Prereq: ./gradlew :converter-archimate:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-archimate/build/libs/archimate2linkedarchi.jar"
MODEL="$DIR/archimate/archisurance.xml"
[ -s "$MODEL" ] || bash "$DIR/update-external-models.sh" archisurance
mkdir -p "$DIR/out"

echo "▸ ArchiSurance → Turtle (with views)"
java -jar "$JAR" convert \
  --input "$MODEL" \
  --output "$DIR/out/archisurance.ttl" \
  --base https://example.org/la/ \
  --model-id archisurance \
  --format turtle \
  --include-views

echo "  Output: out/archisurance.ttl"

echo "▸ ArchiSurance → TriG (named graphs, with views)"
java -jar "$JAR" convert \
  --input "$MODEL" \
  --output "$DIR/out/archisurance.trig" \
  --base https://example.org/la/ \
  --model-id archisurance \
  --format trig \
  --include-views

echo "  Output: out/archisurance.trig"

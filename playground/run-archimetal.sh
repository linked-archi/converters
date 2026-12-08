#!/bin/bash
# ArchiMetal Case Study → Turtle + TriG
#
# Uses the official ArchiMetal Exchange XML from The Open Group — a larger
# reference model (~562 elements, ~760 relationships, 83 views, all layers).
#
# Source: https://www.opengroup.org/xsd/archimate/examples/Case_Studies/ArchiMetal.xml
# Local copy: archimate/archimetal.xml (update with: ./update-external-models.sh)
#
# Prereq: ./gradlew :converter-archimate:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-archimate/build/libs/archimate2linkedarchi.jar"
MODEL="$DIR/archimate/archimetal.xml"
[ -s "$MODEL" ] || bash "$DIR/update-external-models.sh" archimetal
mkdir -p "$DIR/out"

echo "▸ ArchiMetal → Turtle (with views)"
java -jar "$JAR" convert \
  --input "$MODEL" \
  --output "$DIR/out/archimetal.ttl" \
  --base https://example.org/la/ \
  --model-id archimetal \
  --format turtle \
  --include-views

echo "  Output: out/archimetal.ttl"

echo "▸ ArchiMetal → TriG (named graphs, with views)"
java -jar "$JAR" convert \
  --input "$MODEL" \
  --output "$DIR/out/archimetal.trig" \
  --base https://example.org/la/ \
  --model-id archimetal \
  --format trig \
  --include-views

echo "  Output: out/archimetal.trig"

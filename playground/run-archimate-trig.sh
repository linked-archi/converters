#!/bin/bash
# ArchiMate Exchange XML → TriG (named graphs preserved)
#
# Output types: am:BusinessActor, am:ApplicationComponent, am:Serving, etc.
# Namespace:    https://meta.linked.archi/archimate3/onto#
# Named graphs: .../graph/semantic, .../graph/provenance
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-archimate:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-archimate/build/libs/archimate2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ ArchiMate → TriG (named graphs)"
java -jar "$JAR" convert \
  --input "$DIR/archimate/payment-platform.xml" \
  --output "$DIR/out/archimate.trig" \
  --base https://example.org/la/ \
  --model-id payment-platform \
  --format trig

echo "  Output: out/archimate.trig"

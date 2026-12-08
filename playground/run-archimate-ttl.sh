#!/bin/bash
# ArchiMate Exchange XML → Turtle (flat, all graphs merged)
#
# Output types: am:BusinessActor, am:ApplicationComponent, am:Serving, etc.
# Namespace:    https://meta.linked.archi/archimate3/onto#
# Note:         Turtle does not support named graphs — all triples are merged.
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-archimate:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-archimate/build/libs/archimate2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ ArchiMate → Turtle (flat)"
java -jar "$JAR" convert \
  --input "$DIR/archimate/payment-platform.xml" \
  --output "$DIR/out/archimate.ttl" \
  --base https://example.org/la/ \
  --model-id payment-platform \
  --format ttl

echo "  Output: out/archimate.ttl"

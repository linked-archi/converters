#!/bin/bash
# Backstage catalog → TriG using --diagrams-index (multi-repo pattern)
#
# This demonstrates the index-driven mode for processing catalog files
# collected from multiple repositories. The index file controls:
# - Which files to process (others are ignored)
# - Stable model IDs (independent of filename)
# - Publish/draft status filtering
#
# Output types: bs:Component, bs:System, bs:API, bs:Resource, bs:Domain, bs:Group
# Namespace:    https://meta.linked.archi/backstage/onto#
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-backstage:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-backstage/build/libs/backstage2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ Backstage (indexed) → TriG"
java -jar "$JAR" convert \
  "$DIR/backstage/sample-catalog.yaml" \
  --base-iri https://example.org/la/ \
  --format TRIG \
  --diagrams-root "$DIR/backstage" \
  --diagrams-index "$DIR/backstage/catalog-index.yaml" \
  -o "$DIR/out/backstage-indexed.trig"

echo "  Output: out/backstage-indexed.trig"
echo "  Model ID from index: payment-catalog"

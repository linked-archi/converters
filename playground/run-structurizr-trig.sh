#!/bin/bash
# Structurizr workspace JSON → TriG (C4 ontology, named graphs preserved)
#
# Output types: c4:Person, c4:SoftwareSystem, c4:Container, c4:Component, c4:Using
# Namespace:    https://meta.linked.archi/c4/onto#
# Named graphs: .../graph/semantic, .../graph/views, .../graph/provenance
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-structurizr:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-structurizr/build/libs/structurizr2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ Structurizr/C4 → TriG (named graphs)"
java -jar "$JAR" convert \
  "$DIR/structurizr/sample-workspace.json" \
  --base-iri https://example.org/la/ \
  --model-id payment-platform \
  --format TRIG \
  -o "$DIR/out/structurizr.trig"

echo "  Output: out/structurizr.trig"

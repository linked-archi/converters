#!/bin/bash
# Structurizr workspace JSON → Turtle (C4 ontology, flat)
#
# Output types: c4:Person, c4:SoftwareSystem, c4:Container, c4:Component, c4:Using
# Namespace:    https://meta.linked.archi/c4/onto#
# Note:         Turtle does not support named graphs — all triples are merged.
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-structurizr:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-structurizr/build/libs/structurizr2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ Structurizr/C4 → Turtle (flat)"
java -jar "$JAR" convert \
  "$DIR/structurizr/sample-workspace.json" \
  --base-iri https://example.org/la/ \
  --model-id payment-platform \
  --format TURTLE \
  -o "$DIR/out/structurizr.ttl"

echo "  Output: out/structurizr.ttl"

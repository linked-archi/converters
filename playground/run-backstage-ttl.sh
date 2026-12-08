#!/bin/bash
# Backstage catalog YAML → Turtle (Backstage ontology, flat)
#
# Output types: bs:Component, bs:System, bs:API, bs:Resource, bs:Domain, bs:Group, bs:User
# Namespace:    https://meta.linked.archi/backstage/onto#
# Note:         Turtle does not support named graphs — all triples are merged.
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-backstage:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-backstage/build/libs/backstage2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ Backstage → Turtle (flat)"
java -jar "$JAR" convert \
  "$DIR/backstage/sample-catalog.yaml" \
  --base-iri https://example.org/la/ \
  --model-id payment-catalog \
  --format TURTLE \
  -o "$DIR/out/backstage.ttl"

echo "  Output: out/backstage.ttl"

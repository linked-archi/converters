#!/bin/bash
# Backstage catalog YAML → TriG (Backstage ontology, named graphs preserved)
#
# Output types: bs:Component, bs:System, bs:API, bs:Resource, bs:Domain, bs:Group, bs:User
#               bs:Ownership, bs:SystemMembership, bs:APIProvision, bs:APIConsumption, etc.
# Namespace:    https://meta.linked.archi/backstage/onto#
# Named graphs: .../graph/semantic, .../graph/provenance
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-backstage:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-backstage/build/libs/backstage2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ Backstage → TriG (named graphs)"
java -jar "$JAR" convert \
  "$DIR/backstage/sample-catalog.yaml" \
  --base-iri https://example.org/la/ \
  --model-id payment-catalog \
  --format TRIG \
  -o "$DIR/out/backstage.trig"

echo "  Output: out/backstage.trig"

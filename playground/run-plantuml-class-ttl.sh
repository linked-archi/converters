#!/bin/bash
# PlantUML class diagram → Turtle (flat, all graphs merged)
#
# Output types: uml:Class, uml:Interface, uml:Enumeration, uml:Composition, etc.
# Namespace:    https://meta.linked.archi/uml/onto#
# Note:         Turtle does not support named graphs — all triples are merged.
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-plantuml:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-plantuml/build/libs/plantuml2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ PlantUML class → Turtle (flat)"
java -jar "$JAR" convert \
  "$DIR/plantuml/inventory-domain.puml" \
  --base-iri https://example.org/la/ \
  --format TURTLE \
  --diagrams-root "$DIR/plantuml" \
  --diagrams-index "$DIR/plantuml/diagram-index.yaml" \
  -o "$DIR/out/plantuml-class.ttl"

echo "  Output: out/plantuml-class.ttl"

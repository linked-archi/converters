#!/bin/bash
# PlantUML class diagram → TriG (named graphs preserved)
#
# Output types: uml:Class, uml:Interface, uml:Enumeration, uml:Composition, etc.
# Namespace:    https://meta.linked.archi/uml/onto#
# Named graphs: .../graph/semantic, .../graph/views, .../graph/provenance
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-plantuml:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-plantuml/build/libs/plantuml2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ PlantUML class → TriG (named graphs)"
java -jar "$JAR" convert \
  "$DIR/plantuml/inventory-domain.puml" \
  --base-iri https://example.org/la/ \
  --format TRIG \
  --diagrams-root "$DIR/plantuml" \
  --diagrams-index "$DIR/plantuml/diagram-index.yaml" \
  -o "$DIR/out/plantuml-class.trig"

echo "  Output: out/plantuml-class.trig"

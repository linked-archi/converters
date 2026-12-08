#!/bin/bash
# BPMN full ontology → TriG (named graphs preserved)
#
# Output types: bpmn:Process, bpmn:UserTask, bpmn:SequenceFlow, etc.
# Namespace:    https://meta.linked.archi/bpmn/onto#
# Named graphs: .../graph/semantic, .../graph/views, .../graph/provenance
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-bpmn:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-bpmn/build/libs/bpmn2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ BPMN Full → TriG (named graphs)"
java -jar "$JAR" convert \
  "$DIR/bpmn/order-fulfillment.bpmn" \
  "$DIR/bpmn/returns-handling.bpmn" \
  --base-iri https://example.org/la/ \
  --format TRIG \
  --include-di \
  --diagrams-root "$DIR/bpmn" \
  --diagrams-index "$DIR/bpmn/diagram-index.yaml" \
  -o "$DIR/out/bpmn-full.trig"

echo "  Output: out/bpmn-full.trig"
echo "  Model:  https://example.org/la/bpmn/order-domain — two views, one namespace"

#!/bin/bash
# BPMN full ontology → Turtle (flat, all graphs merged)
#
# Output types: bpmn:Process, bpmn:UserTask, bpmn:SequenceFlow, etc.
# Namespace:    https://meta.linked.archi/bpmn/onto#
# Note:         Turtle does not support named graphs — all triples are merged.
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-bpmn:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-bpmn/build/libs/bpmn2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ BPMN Full → Turtle (flat)"
java -jar "$JAR" convert \
  "$DIR/bpmn/order-fulfillment.bpmn" \
  "$DIR/bpmn/returns-handling.bpmn" \
  --base-iri https://example.org/la/ \
  --format TURTLE \
  --include-di \
  --diagrams-root "$DIR/bpmn" \
  --diagrams-index "$DIR/bpmn/diagram-index.yaml" \
  -o "$DIR/out/bpmn-full.ttl"

echo "  Output: out/bpmn-full.ttl"

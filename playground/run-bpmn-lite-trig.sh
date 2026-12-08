#!/bin/bash
# BPMN Lite ontology → TriG (named graphs preserved)
#
# Output types: bpmnl:Process, bpmnl:UserTask, bpmnl:SequenceFlow, etc.
# Namespace:    https://meta.linked.archi/bpmn-lite/onto#
# Named graphs: .../graph/semantic, .../graph/views, .../graph/provenance
# Config:       config/type-mapping-bpmn-lite.yml
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-bpmn:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-bpmn/build/libs/bpmn2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ BPMN Lite → TriG (named graphs)"
java -jar "$JAR" convert \
  "$DIR/bpmn/order-fulfillment.bpmn" \
  --base-iri https://example.org/la/ \
  --model-id order-fulfillment \
  --format TRIG \
  --include-di \
  --type-mapping "$DIR/config/type-mapping-bpmn-lite.yml" \
  -o "$DIR/out/bpmn-lite.trig"

echo "  Output: out/bpmn-lite.trig"

#!/bin/bash
# BPMN → SVG (notation-faithful, rendered from the BPMNDI geometry in the XML)
#
# Reads the same diagram-index.yaml as `convert`: drafts are skipped, and each SVG is
# named after the view it depicts. With --base-iri every shape becomes a hyperlink to its
# element IRI — which lives in the *model* namespace shared by both views, matching what
# `convert` mints.
#
# --shape-config is optional; it overrides fill/stroke/icon per BPMN element type.
#
# Prereq: ./gradlew :converter-bpmn:shadowJar
set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-bpmn/build/libs/bpmn2linkedarchi.jar"
mkdir -p "$DIR/out/svg"
echo "▸ BPMN → SVG (hyperlinked to element IRIs)"
java -jar "$JAR" render \
  "$DIR/bpmn/order-fulfillment.bpmn" \
  "$DIR/bpmn/returns-handling.bpmn" \
  --base-iri https://example.org/la/ \
  --diagrams-root "$DIR/bpmn" \
  --diagrams-index "$DIR/bpmn/diagram-index.yaml" \
  --shape-config "$DIR/config/shape-config-bpmn.yml" \
  -o "$DIR/out/svg"
echo "  Output: out/svg/order-fulfillment.svg, out/svg/returns-handling.svg (one per view)"

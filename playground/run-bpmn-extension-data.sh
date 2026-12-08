#!/bin/bash
# BPMN extension data → cross-model links and custom properties in the graph
#
# Maps foreign children of bpmn:extensionElements onto the elements they annotate. Each child's own
# qualified name is the predicate:
#   - rdf:resource, or text naming a declared CURIE, makes it a link
#   - any other text makes it a literal
#
# Predicates are terms from published ontologies: arch: (Linked.Archi core), am: (ArchiMate 3),
# owl: and skos:. The x: namespace is only for data no published ontology has a term for.
#
# No namespace option is needed for predicates: XML resolves prefixes in element names. Only bare
# rdf:resource values need --ns-global-id, since an attribute value is text XML will not resolve.
#
# Prereq: ./gradlew :converter-bpmn:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-bpmn/build/libs/bpmn2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ BPMN extension data → TriG"
java -jar "$JAR" convert \
  "$DIR/bpmn/geo-mapping-linked.bpmn" \
  --base-iri https://example.org/la/ \
  --model-id geo-mapping \
  --format TRIG \
  --include-di \
  --emit-skos-labels \
  --emit-skos-notation \
  --emit-extension-data \
  --ns-global-id https://example.org/graph/ \
  --type-mapping "$DIR/config/extension-namespaces.yml" \
  -o "$DIR/out/bpmn-extension-data.trig"

echo "  Output: out/bpmn-extension-data.trig"
echo
echo "  Links that reached the graph:"
grep -E "am:realizes|am:serves|arch:refines|arch:masterDataSource|sameAs|skos:related" \
  "$DIR/out/bpmn-extension-data.trig" || true
echo
echo "  Data with no published term:"
grep -E "vocab:" "$DIR/out/bpmn-extension-data.trig" || true

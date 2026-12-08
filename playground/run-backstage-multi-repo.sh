#!/bin/bash
# Backstage multi-repo catalog → TriG using --diagrams-index
#
# Demonstrates processing catalog files collected from multiple repositories.
# The index file (multi-repo-index.yaml) controls:
#   - Which files to process (repo-payments/ and repo-platform/)
#   - Stable model IDs per file (independent of filename)
#   - Publish/draft status filtering
#
# Directory structure simulating multi-repo collection:
#   backstage/
#   ├── multi-repo-index.yaml        ← the index
#   ├── repo-payments/
#   │   └── catalog-info.yaml        ← payment team's entities
#   └── repo-platform/
#       └── catalog-info.yaml        ← platform team's entities
#
# Output types: bs:Component, bs:System, bs:API, bs:Resource, bs:Domain, bs:Group
# Namespace:    https://meta.linked.archi/backstage/onto#
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-backstage:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-backstage/build/libs/backstage2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ Backstage (multi-repo indexed) → TriG"
java -jar "$JAR" convert \
  "$DIR/backstage/repo-payments/catalog-info.yaml" \
  "$DIR/backstage/repo-platform/catalog-info.yaml" \
  --base-iri https://example.org/la/ \
  --format TRIG \
  --diagrams-root "$DIR/backstage" \
  --diagrams-index "$DIR/backstage/multi-repo-index.yaml" \
  -o "$DIR/out/backstage-multi-repo.trig"

echo "  Output: out/backstage-multi-repo.trig"
echo ""
echo "  Model IDs from index:"
echo "    - payments-services  (from repo-payments/catalog-info.yaml)"
echo "    - platform-org       (from repo-platform/catalog-info.yaml)"

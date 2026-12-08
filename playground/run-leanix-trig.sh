#!/bin/bash
# LeanIX fact sheet export → TriG, index-driven
#
# The input is a committed export, not a live workspace: fetching is a separate tool
# (leanix-pull) so that a conversion reads a file and is reproducible. See
# ./run-leanix-pull.sh for the fetching half, and docs/converters/leanix.md.
#
# What this shows:
# - Element IRIs minted from LeanIX fact sheet UUIDs, so a rename does not move one
# - One edge exported from both ends collapsing into one relationship, pointing the way the
#   published ontology declares (dct:type carries both field names the workspace used)
# - relApplicationToInterface and relInterfaceToProviderApplication — names that are not each
#   other's mirror — merging onto one lmm:Provides, because the mapping is semantic
# - The capability hierarchy as lmm:FactSheetHierarchy, with skos:broader alongside it
# - A relation leaving the pulled scope: relApplicationToOwningUserGroup names a fact sheet
#   that was not pulled, so the converter warns and leaves the far end untyped
# - relPlatformToApplication → lmm:Runs, platform -> application, as SAP's meta model draws it
# - Extension data from the index: am:realizes into a cross-model graph
#
# Output types: lmm:FactSheet + lmm:Application, lmm:BusinessCapability, lmm:Interface,
#               lmm:ITComponent, lmm:Platform; relationships lmm:Uses, lmm:Supports,
#               lmm:Provides, lmm:Consumes, lmm:FactSheetHierarchy, lmm:Runs
# Attributes:   lmm:factSheetStatus, lmm:completion, ap:atLifecycleStage, lmm:hasLifecyclePhase,
#               lmm:hasTag, lmm:hasSubscription — all published terms
# People:       --emit-stakeholders mints an arch:Stakeholder per subscriber and arch:conceptOwner
#               from the ACCOUNTABLE one, so "who owns this" is answerable without knowing the
#               graph came from LeanIX. Note the RESPONSIBLE subscriber does NOT become an owner.
# Namespace:    https://meta.linked.archi/leanix/onto#  (published — SAP LeanIX Meta Model v4)
#
# Available --format values: TRIG | TURTLE | JSONLD | RDFXML | NTRIPLES
#
# Prereq: ./gradlew :converter-leanix:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-leanix/build/libs/leanix2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ LeanIX (indexed) → TriG"
java -jar "$JAR" convert \
  "$DIR/leanix/factsheets.json" \
  --base-iri https://example.org/la/ \
  --format TRIG \
  --diagrams-root "$DIR/leanix" \
  --diagrams-index "$DIR/leanix/factsheet-index.yaml" \
  --emit-extension-data \
  --ns-global-id https://example.org/graph/ \
  --ns-vocab https://example.org/vocab# \
  --emit-stakeholders \
  -o "$DIR/out/leanix.trig"

echo "  Output: out/leanix.trig"
echo "  Model ID from index: leanix-acme"

echo "▸ LeanIX → TriG, mapped onto ArchiMate classes"
java -jar "$JAR" convert \
  "$DIR/leanix/factsheets.json" \
  --base-iri https://example.org/la/ \
  --format TRIG \
  --model-id leanix-acme-archimate \
  --type-mapping "$DIR/config/type-mapping-leanix.yml" \
  -o "$DIR/out/leanix-archimate.trig"

echo "  Output: out/leanix-archimate.trig"

#!/bin/bash
# LeanIX workspace → fact sheet export (the fetching half of the pipeline)
#
# This one talks to a real workspace, so unlike every other playground script it needs
# credentials and cannot run offline. It is here to be read and copied rather than run blind.
#
#   export LEANIX_API_TOKEN='…'        # from a technical user, Administration > Technical Users
#   export LEANIX_SUBDOMAIN='acme'     # 'acme' in https://acme.leanix.net
#   ./run-leanix-pull.sh
#
# FIRST RUN: introspect before you pull. A LeanIX metamodel is configured per tenant, so the
# built-in field names are the documented ones rather than yours — and a field that does not exist
# is a GraphQL error that fails the whole query for its type. `introspect` reads the workspace's own
# schema and writes a configuration from it:
#
#   ./run-leanix-pull.sh introspect
#
# Without credentials it prints the query it would send instead, which is the useful half you
# can check against your own workspace in GraphiQL (Administration > Developers > Tools).
#
# Prereq: ./gradlew :leanix-pull:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../leanix-pull/build/libs/leanix-pull.jar"
OUT="$DIR/out/leanix-pull"
mkdir -p "$OUT"

if [ -z "${LEANIX_API_TOKEN:-}" ] || [ -z "${LEANIX_SUBDOMAIN:-}" ]; then
  echo "▸ No LEANIX_API_TOKEN / LEANIX_SUBDOMAIN set — printing the queries instead."
  echo "  Paste one into GraphiQL to check it against your workspace's own data model:"
  echo "  field and relation names are configured per workspace, so nothing else can tell you."
  echo
  java -jar "$JAR" print-query --config "$DIR/config/leanix-pull.yml" --type Application
  exit 0
fi

if [ "${1:-}" = "introspect" ]; then
  echo "▸ Reading the workspace's GraphQL schema"
  java -jar "$JAR" introspect \
    --subdomain "$LEANIX_SUBDOMAIN" \
    -o "$OUT/leanix-pull.yml" \
    --save-schema "$OUT/schema.json"
  echo "  Review the field selections in out/leanix-pull/leanix-pull.yml, then run without arguments."
  exit 0
fi

echo "▸ Pulling BusinessCapability, Application, Interface from $LEANIX_SUBDOMAIN"
java -jar "$JAR" pull \
  --subdomain "$LEANIX_SUBDOMAIN" \
  --config "$DIR/config/leanix-pull.yml" \
  --type BusinessCapability,Application,Interface \
  -o "$OUT/factsheets.json" \
  --write-index

echo "▸ Which of it reaches a published class"
java -jar "$JAR" pull --help >/dev/null 2>&1 || true
java -jar "$DIR/../converter-leanix/build/libs/leanix2linkedarchi.jar" \
  mapping-report "$OUT/factsheets.json" || true

echo "  Output: out/leanix-pull/factsheets.json"
echo "  Commit that file: an unchanged workspace produces an unchanged file, so the diff is"
echo "  the change in the inventory. Then convert it with ./run-leanix-trig.sh."

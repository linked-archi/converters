#!/bin/bash
# Runs all playground examples.
# Prereq: ./gradlew build (from project root)

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"

echo "══════════════════════════════════════════════════════════"
echo " Linked.Archi Converters — Playground"
echo "══════════════════════════════════════════════════════════"
echo ""

# run-leanix-trig.sh is included; run-leanix-pull.sh deliberately is not. It is the only script
# that needs credentials and a reachable workspace, so running it here would make "run the
# playground" fail for everyone without a LeanIX tenant.
for script in "$DIR"/run-archi*.sh "$DIR"/run-backstage*.sh "$DIR"/run-bpmn*.sh \
              "$DIR"/run-leanix-trig.sh "$DIR"/run-plantuml*.sh "$DIR"/run-structurizr*.sh; do
  [ -f "$script" ] && bash "$script"
  echo ""
done

echo "══════════════════════════════════════════════════════════"
echo " All outputs:"
echo "══════════════════════════════════════════════════════════"
ls -lh "$DIR/out/"

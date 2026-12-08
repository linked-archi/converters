#!/bin/bash
# Several diagrams as views of ONE model
#
# The index (plantuml/diagram-index.yaml) names the model `shop` and lists three views.
# Converting all three in one run puts them in one namespace:
#
#   .../plantuml/shop                          the arch:Model
#   .../plantuml/shop/graph/{semantic,views,provenance}
#   .../plantuml/shop/view/inventory-domain    arch:View
#   .../plantuml/shop/view/stock-replenishment arch:View
#   .../plantuml/shop/view/checkout-sequence   arch:View
#   .../plantuml/shop/element/Warehouse        ONE element, drawn in two of those views
#
# Compare with run-plantuml-class-trig.sh, which converts a single view of the same model.
#
# Prereq: ./gradlew :converter-plantuml:shadowJar

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$DIR/../converter-plantuml/build/libs/plantuml2linkedarchi.jar"
mkdir -p "$DIR/out"

echo "▸ PlantUML — three views of one model → TriG"
java -jar "$JAR" convert \
  "$DIR/plantuml/inventory-domain.puml" \
  "$DIR/plantuml/stock-replenishment.puml" \
  "$DIR/plantuml/checkout-sequence.puml" \
  --base-iri https://example.org/la/ \
  --format TRIG \
  --diagrams-root "$DIR/plantuml" \
  --diagrams-index "$DIR/plantuml/diagram-index.yaml" \
  -o "$DIR/out/plantuml-shop.trig"

echo "  Output: out/plantuml-shop.trig"
echo "  Model:  https://example.org/la/plantuml/shop"
echo "  Views:  inventory-domain, stock-replenishment, checkout-sequence"
echo "  Shared: Warehouse / StockItem / Supplier — one element each, two views apiece"

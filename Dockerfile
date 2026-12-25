# Multi-stage Dockerfile for all Linked.Archi converters
#
# Build:   docker build -t linkedarchi-converters .
#
# Run any converter:
#   docker run --rm -v "$PWD:/work" -w /work linkedarchi-converters \
#     bpmn2linkedarchi convert process.bpmn --base-iri https://example.org/la/ --format TRIG -o out.trig
#
#   docker run --rm -v "$PWD:/work" -w /work linkedarchi-converters \
#     plantuml2linkedarchi convert diagram.puml --base-iri https://example.org/la/ --format TRIG -o out.trig
#
#   docker run --rm -v "$PWD:/work" -w /work linkedarchi-converters \
#     backstage2linkedarchi convert catalog.yaml --base-iri https://example.org/la/ --format TRIG -o out.trig
#
# Fetch a LeanIX workspace, then convert the export it writes (two steps, on purpose):
#   docker run --rm -v "$PWD:/work" -w /work -e LEANIX_API_TOKEN linkedarchi-converters \
#     leanix-pull pull --subdomain acme --type BusinessCapability,Application,Interface \
#       -o models/leanix/factsheets.json --write-index
#
#   docker run --rm -v "$PWD:/work" -w /work linkedarchi-converters \
#     leanix2linkedarchi convert models/leanix/factsheets.json --base-iri https://example.org/la/ \
#       --format TRIG -o out.trig
#
# Available commands:
#   archimate2linkedarchi, bpmn2linkedarchi, plantuml2linkedarchi,
#   structurizr2linkedarchi, backstage2linkedarchi, leanix2linkedarchi,
#   leanix-pull, backstage-pull

# Collect Backstage descriptors from the repositories a manifest names, then convert them, passing
# the source map so provenance names the upstream repository rather than this one:
#   docker run --rm -v "$PWD:/work" -w /work -e BACKSTAGE_PULL_TOKEN linkedarchi-converters \
#     backstage-pull pull --sources catalogs/sources.yaml -o catalogs --write-index \
#       --model-id service-catalog
#
#   docker run --rm -v "$PWD:/work" -w /work linkedarchi-converters \
#     backstage2linkedarchi convert catalogs --base-iri https://example.org/la/ \
#       --source-map catalogs/catalog-sources.yaml --format TRIG -o out.trig

# ── Stage 1: Build ─────────────────────────────────────────────────
FROM gradle:9-jdk25 AS builder
ARG CONVERTER_VERSION=""

WORKDIR /project
COPY . .
RUN ./gradlew build --no-daemon -x test ${CONVERTER_VERSION:+"-PconverterVersion=$CONVERTER_VERSION"}

# ── Stage 2: Runtime ───────────────────────────────────────────────
FROM eclipse-temurin:25-jre-alpine

# Install the security updates that Alpine published after this base image was built.
# Docker caches this step. Build with --pull --no-cache to get the newest updates.
RUN apk upgrade --no-cache

# ── Image identity, for the provenance graph ───────────────────────
#
# A container cannot discover its own tag or digest — there is no API inside it for that — so what
# is knowable at build time is baked in here. The digest deliberately is not: it does not exist
# until after `docker push`, which is why a caller's CI_JOB_IMAGE outranks these. See ADR 0008.
#
#   IMAGE_REF       the image as tagged, e.g. registry.gitlab.com/…/converters:abc12345
#   SOURCE_REVISION the converter commit this image was built from
#   IMAGE_VERSION   the project version
#   SOURCE_URL      the project the source came from, for composing a commit link
#
# All four default to empty, and SOURCE_URL especially must not default to this project's URL. A
# fork or self-hosted build passing its own SOURCE_REVISION would then publish a commit link into
# *this* repository for a sha that does not exist here — a false statement, asserted as fact, in
# every graph that image produces. Empty means the converter says nothing, which is always safe.
ARG IMAGE_REF=""
ARG SOURCE_REVISION=""
ARG IMAGE_VERSION=""
ARG SOURCE_URL=""

LABEL org.opencontainers.image.title="Linked.Archi Converters"
LABEL org.opencontainers.image.description="All Linked.Archi notation converters in one image"
LABEL org.opencontainers.image.source="${SOURCE_URL}"
LABEL org.opencontainers.image.version="${IMAGE_VERSION}"
LABEL org.opencontainers.image.revision="${SOURCE_REVISION}"
LABEL org.opencontainers.image.licenses="Apache-2.0"

# Read by ImageIdentity. LA_IMAGE_REF_BUILD is the baked fallback, distinct from LA_IMAGE_REF so a
# caller can override at run time without overwriting what the build knew.
#
# The revision is baked as a bare sha, not a URL: a plain `docker build` passes no build args, and a
# URL assembled here would then read ".../-/commit/" and be published as a link to nowhere. The
# converter composes the URL only when it has a revision to compose it from.
ENV LA_IMAGE_REF_BUILD="${IMAGE_REF}"
ENV LA_SOURCE_REVISION="${SOURCE_REVISION}"
ENV LA_SOURCE_URL="${SOURCE_URL}"

# Install all converter JARs
COPY --from=builder /project/LICENSE /project/NOTICE /opt/converters/
COPY --from=builder /project/third-party/ /opt/converters/third-party/
COPY --from=builder /project/converter-archimate/build/libs/archimate2linkedarchi.jar /opt/converters/archimate2linkedarchi.jar
COPY --from=builder /project/converter-bpmn/build/libs/bpmn2linkedarchi.jar /opt/converters/bpmn2linkedarchi.jar
COPY --from=builder /project/converter-plantuml/build/libs/plantuml2linkedarchi.jar /opt/converters/plantuml2linkedarchi.jar
COPY --from=builder /project/converter-structurizr/build/libs/structurizr2linkedarchi.jar /opt/converters/structurizr2linkedarchi.jar
COPY --from=builder /project/converter-backstage/build/libs/backstage2linkedarchi.jar /opt/converters/backstage2linkedarchi.jar
COPY --from=builder /project/converter-leanix/build/libs/leanix2linkedarchi.jar /opt/converters/leanix2linkedarchi.jar
# Not a converter — it fetches a LeanIX workspace into an export file. Installed here so one image
# can run both halves of the pipeline; they stay separate commands so they fail, and are scheduled,
# independently.
COPY --from=builder /project/leanix-pull/build/libs/leanix-pull.jar /opt/converters/leanix-pull.jar
# Also not a converter — it fetches catalog descriptors from the repositories that own them, and
# records the commit each one came from, which is the one fact nothing downstream can reconstruct.
COPY --from=builder /project/backstage-pull/build/libs/backstage-pull.jar /opt/converters/backstage-pull.jar

# Create wrapper scripts so users can call converters by name
RUN for jar in /opt/converters/*.jar; do \
      name=$(basename "$jar" .jar); \
      printf '#!/bin/sh\nexec java -jar /opt/converters/%s.jar "$@"\n' "$name" > /usr/local/bin/"$name"; \
      chmod +x /usr/local/bin/"$name"; \
    done

# Default: show available converters
COPY <<'EOF' /usr/local/bin/help
#!/bin/sh
echo "Linked.Archi Converters"
echo ""
echo "Available commands:"
echo "  archimate2linkedarchi   — ArchiMate Exchange XML → RDF"
echo "  bpmn2linkedarchi        — BPMN 2.0 XML → RDF"
echo "  plantuml2linkedarchi    — PlantUML diagrams → RDF"
echo "  structurizr2linkedarchi — Structurizr workspace JSON → RDF"
echo "  backstage2linkedarchi   — Backstage catalog YAML → RDF"
echo "  leanix2linkedarchi      — LeanIX fact sheet export → RDF"
echo ""
echo "  leanix-pull             — LeanIX workspace → fact sheet export (GraphQL; no RDF)"
echo "  backstage-pull          — catalog descriptors from their repositories, with commits (no RDF)"
echo ""
echo "Usage:"
echo "  docker run --rm -v \"\$PWD:/work\" -w /work linkedarchi-converters \\"
echo "    bpmn2linkedarchi convert process.bpmn --base-iri https://example.org/ --format TRIG -o out.trig"
EOF
RUN chmod +x /usr/local/bin/help

ENTRYPOINT []
CMD ["help"]

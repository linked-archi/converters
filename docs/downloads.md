# Downloads

## Current release — 1.4.0

Released **2026-12-15**.

!!! warning "Requires a Java 25 runtime"
    RDF4J 6.0.0 ships Java 25 bytecode, so the JARs do not start on JRE 21 —
    they fail with `UnsupportedClassVersionError`. Install a JRE 25+ (Temurin,
    Corretto, or any OpenJDK 25) before upgrading.

!!! warning "Identifiers move — readers change before upgrading"
    What a source identifies a thing by is a `dcterms:identifier` now, in every
    converter; it was a `skos:notation`. A reader that finds an element, a
    relationship or a view by its notation finds none: read `dcterms:identifier`,
    or both for graphs converted before and after. No IRI moves. In ArchiMate
    output, a property value with a language is a literal in that language and its
    pair gets a new IRI, and a folder's name is in its label's language. See
    [Release Notes](changelog.md).

What changed in this release:

- **A source's identifiers are `dcterms:identifier`**, in all six converters. A
  `skos:notation` is left for a name a converter composes. `--emit-identifiers`
  replaces `--emit-skos-notation`, which is still accepted in this release and
  removed in the next. See
  [ADR 0012](architecture/decisions/0012-source-identifiers.md).
- **ArchiMate: every name and documentation in its language.** A `<name>` or
  `<documentation>` given once for each language is kept for each, a name that
  says nothing is no name, and the model's own documentation and properties are
  read. A folder's labels are its names, each in its language.
- **ArchiMate: a property keeps each of its values**, each in its language, and an
  amount with its currency as a `schema:MonetaryAmount`. See
  [How each property key is emitted](converters/archimate.md#how-each-property-key-is-emitted).
- **ArchiMate: what a diagram says.** A line that draws no relationship keeps its
  label, a connection's `sourceAttachment` and `targetAttachment` are its route's
  ends, and a `Label` that holds nodes is a group.
- **ArchiMate: the identifiers a file gives** the model and its folders are kept.

Full list: [Release Notes](changelog.md).

Verify what you downloaded:

```bash
java -jar bpmn2linkedarchi.jar --version
# bpmn2linkedarchi 1.4.0
```

## Where to get it

| Source | Versioned? | Authentication | Best for |
|--------|------------|----------------|----------|
| [GitHub Releases](#github-releases-pinned-versions) | One set per release tag | None | Reproducible downloads and CI |
| [GitHub Pages](#github-pages-latest-main-build) | Latest `main` build | None | Trying development builds |
| [GHCR image](#docker) | Release tags and immutable digests | None for public pulls | Running without a local Java installation |

<a id="package-registry-pinned-versions"></a>

## GitHub Releases — pinned versions

[Releases](https://github.com/linked-archi/converters/releases) contain both
archives, all eight executable JARs, `SHA256SUMS`, `VERSION`, `SOURCE_REVISION`,
`SOURCE_URL`, and `IMAGE_REF`. The latter contains the GHCR image digest.

```bash
VERSION=1.4.0
assets="https://github.com/linked-archi/converters/releases/download/v$VERSION"
curl -fLO "$assets/linked-archi-converters-$VERSION.tar"
curl -fLO "$assets/SHA256SUMS"
# Check the one downloaded archive. macOS also supports: shasum -a 256 -c
awk -v file="./linked-archi-converters-$VERSION.tar" '$2 == file' SHA256SUMS | sha256sum -c -
tar -xf "linked-archi-converters-$VERSION.tar"
export PATH="$PWD/linked-archi-converters-$VERSION/bin:$PATH"
bpmn2linkedarchi --version
```

Download an individual JAR with `curl -fLO "$assets/bpmn2linkedarchi.jar"`.
Published releases are retained; corrections receive a new version.

## GitHub Pages — latest `main` build

[Pages downloads](https://linked-archi.github.io/converters/downloads/)
track the latest successful `main` build. They can be ahead of the release above.

### Distribution bundle

The [latest TAR](https://linked-archi.github.io/converters/downloads/linked-archi-converters-latest.tar)
contains all eight launchers and JARs, example configuration, documentation,
project licensing and third-party notices.

```bash
base=https://linked-archi.github.io/converters/downloads
curl -fLO "$base/linked-archi-converters-latest.tar"
tar -xf linked-archi-converters-latest.tar
# The extracted directory includes the version printed by:
curl -fsSL "$base/VERSION"
```

### Individual tools

Each JAR requires Java 25 or later. Use `--help` to see its commands.

| Tool | Latest JAR |
|------|------------|
| ArchiMate | [archimate2linkedarchi.jar](https://linked-archi.github.io/converters/downloads/archimate2linkedarchi.jar) |
| BPMN | [bpmn2linkedarchi.jar](https://linked-archi.github.io/converters/downloads/bpmn2linkedarchi.jar) |
| PlantUML | [plantuml2linkedarchi.jar](https://linked-archi.github.io/converters/downloads/plantuml2linkedarchi.jar) |
| Structurizr / C4 | [structurizr2linkedarchi.jar](https://linked-archi.github.io/converters/downloads/structurizr2linkedarchi.jar) |
| Backstage | [backstage2linkedarchi.jar](https://linked-archi.github.io/converters/downloads/backstage2linkedarchi.jar) |
| LeanIX | [leanix2linkedarchi.jar](https://linked-archi.github.io/converters/downloads/leanix2linkedarchi.jar) |
| LeanIX pull | [leanix-pull.jar](https://linked-archi.github.io/converters/downloads/leanix-pull.jar) |
| Backstage pull | [backstage-pull.jar](https://linked-archi.github.io/converters/downloads/backstage-pull.jar) |

The pullers fetch source data. See [LeanIX pull](leanix/pull.md) and
[Backstage pull](backstage/pull.md) for their input and authentication options.

### Which build is this?

| File | Meaning |
|------|---------|
| `VERSION` | Artifact version, also reported by each tool's `--version` |
| `SOURCE_REVISION` | Full converter source commit SHA |
| `SOURCE_URL` | Source repository URL |
| `IMAGE_REF` | Immutable container reference; attached to tagged releases |
| `SHA256SUMS` | Checksums of the artifacts and metadata |

The first three files and checksums are available both in releases and in the
Pages downloads directory. `VERSION` alone does not distinguish main builds.

When repackaging JARs, pass their source metadata into your image:

```bash
BASE_URL=https://github.com/linked-archi/converters/releases/download/v1.4.0
VERSION=$(curl -fsSL "$BASE_URL/VERSION")
SOURCE_REVISION=$(curl -fsSL "$BASE_URL/SOURCE_REVISION")
SOURCE_URL=$(curl -fsSL "$BASE_URL/SOURCE_URL")
docker build \
  --build-arg "IMAGE_VERSION=$VERSION" \
  --build-arg "SOURCE_REVISION=$SOURCE_REVISION" \
  --build-arg "SOURCE_URL=$SOURCE_URL" \
  -t my-registry/converters:"$VERSION" .
```

Pages updates replace the files in place. Fetch tagged release assets when the
JARs and metadata must come from exactly the same build.

## Docker

The public image is `ghcr.io/linked-archi/converters` and includes Java 25.

| Reference | Content |
|-----------|---------|
| `:1.4.0` / `:v1.4.0` | The 1.4.0 release |
| `:latest` | Latest main build |
| `:<commit-sha>` | A main build identified by its eight-character SHA |
| `@sha256:…` | Exact image content; use the release's `IMAGE_REF` |

```bash
assets=https://github.com/linked-archi/converters/releases/download/v1.4.0
IMAGE_REF="$(curl -fsSL "$assets/IMAGE_REF")"
docker pull "$IMAGE_REF"
docker run --rm -v "$PWD:/work" -w /work "$IMAGE_REF" \
  bpmn2linkedarchi convert process.bpmn --base-iri https://example.org/la/ -o out.trig
```

## Legacy GitLab consumers

The previous GitLab project and its release/download paths are retained during
migration. Existing consumers can continue using their pinned artifacts while
they adopt a verified GitHub release and GHCR digest. The GitLab `v1.2.0` tag
belongs to the legacy history and is not imported into the public GitHub history.
For self-hosted GitLab builds, see [Self-hosting](workflow/self-hosting.md).

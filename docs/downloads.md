# Downloads

## Current release — 1.5.0

Released **2026-12-30**. Only the ArchiMate converter changes. The other seven tools are the
same as in 1.4.1, apart from the version that they report and write into the provenance.

!!! warning "Requires a Java 25 runtime"
    RDF4J 6.0.0 ships Java 25 bytecode, so the JARs do not start on JRE 21 —
    they fail with `UnsupportedClassVersionError`. Install a JRE 25+ (Temurin,
    Corretto, or any OpenJDK 25) before upgrading.

!!! warning "ArchiMate: the IRIs of some folders change"
    When you convert an ArchiMate file again, a folder gets a new IRI in two cases:

    - Its name has letters outside `a` to `z`. *Métier* is `{ns}folder/métier`, where it
      was `{ns}folder/m-tier`.
    - It is in another folder, after a folder with no label. *Processes*, after such a
      folder in *Business*, is `{ns}folder/business--processes`, where it was
      `{ns}folder/processes`.

    The folders in such a folder change with it. If you keep one of these IRIs somewhere,
    for example in a query, replace it. The IRIs of all other folders, and those of
    elements, relationships and views, stay the same.

!!! warning "Upgrading from 1.3.0 or earlier: identifiers moved in 1.4.0"
    Since 1.4.0, what a source identifies a thing by is a `dcterms:identifier`, in
    every converter; it was a `skos:notation`. A reader that finds an element, a
    relationship or a view by its notation finds none: read `dcterms:identifier`,
    or both for graphs converted before and after. The
    [Release Notes](changelog.md) list the other changes of 1.4.0.

What changed in the ArchiMate converter:

- **Folders with names in any script stay separate.** In 1.4.1, folders side by side with
  Greek, Cyrillic or Japanese names became one folder.
- **Folders with no name are kept**, with everything they list. 1.4.1 left them out. Their
  IRIs end in `untitled`, `untitled-2` and so on.
- **What is listed under an item that names an element** is now in the folder of that
  element. 1.4.1 did not read it.
- **Groups and notes in the views of an ArchiMate 2.1 file** are written as groups and
  notes, so that they can be drawn. A fill colour written straight in a node is read.
- **A viewpoint that ArchiMate 3.2 does not have**, such as *Landscape Map*, is kept as a
  viewpoint of the model. 1.4.1 dropped it with a warning.

Full list: [Release Notes](changelog.md).

Verify what you downloaded:

```bash
java -jar bpmn2linkedarchi.jar --version
# bpmn2linkedarchi 1.5.0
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
VERSION=1.5.0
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
BASE_URL=https://github.com/linked-archi/converters/releases/download/v1.5.0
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
| `:1.5.0` / `:v1.5.0` | The 1.5.0 release |
| `:latest` | Latest main build |
| `:<commit-sha>` | A main build identified by its eight-character SHA |
| `@sha256:…` | Exact image content; use the release's `IMAGE_REF` |

```bash
assets=https://github.com/linked-archi/converters/releases/download/v1.5.0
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

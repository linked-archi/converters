# Releasing

## GitHub Actions

[The workflow](https://github.com/linked-archi/converters/blob/main/.github/workflows/converters.yml)
uses the Java 25 toolchain and the repository's Gradle wrapper. It tests and
builds the tar and ZIP archives and invokes every installed launcher from both.

- A push to `main` publishes a commit-tagged image and updates `:latest` on
  GHCR. A separate Pages job builds MkDocs and publishes the latest tar, eight
  JARs, build metadata and checksums under `downloads/`.
- A push of a `vMAJOR.MINOR.PATCH` tag builds the archives and runtime image
  with that version. It publishes the plain and v-prefixed image tags with
  the same digest, then attaches the archives, JARs, `SHA256SUMS`,
  `SOURCE_REVISION`, `SOURCE_URL`, `VERSION` and `IMAGE_REF` to the release.
  `IMAGE_REF` gives consumers the immutable image reference.

Set the repository's Pages source to **GitHub Actions** before running the
Pages job. Set package visibility to public when the image is approved for
anonymous consumers. [Pages configuration](https://docs.github.com/en/pages/getting-started-with-github-pages/configuring-a-publishing-source-for-your-github-pages),
[GHCR visibility](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-container-registry).

Review the resolved runtime versions and refresh the notices in `third-party/`
when dependencies change. The distribution, executable JARs and runtime image
carry the project licence and dependency notices.

## Where the version lives

One place: `converterVersion` in `gradle.properties`. It drives

- the distribution tarball name — `linked-archi-converters-<version>.tar`
- `Implementation-Version` in every JAR manifest
- what each CLI prints for `--version`, read from that manifest at runtime by
  `core/.../cli/ManifestVersionProvider.kt`
- the version metadata attached to GitHub Releases and Pages downloads

There are no hardcoded version strings in the CLIs, so `--version` cannot drift
away from the artifact it came from.

On a **tagged** build, CI passes `-PconverterVersion=<tag without leading v>`, so
the git tag is authoritative even if `gradle.properties` has drifted. A tag
`v1.3.0` produces:

| Artifact | Value |
|----------|-------|
| Distribution | `linked-archi-converters-1.3.0.tar` |
| JAR manifest / `--version` | `1.3.0` |
| GitHub Release | `v1.3.0` |
| Container image | `:1.3.0` and `:v1.3.0`; main uses `:latest` and `:<short-sha>` |
| Release assets | TAR, ZIP, eight JARs, checksums and source/image metadata |

## Cutting a release with the script

```bash
# Prepare everything locally, print the push commands
scripts/release.sh 1.3.0

# Same, then push the branch and the tag
scripts/release.sh 1.3.0 --push

# Show what would happen, change nothing
scripts/release.sh 1.3.0 --dry-run
```

The script refuses to continue unless the release is actually ready. It checks
that the working tree is clean, that you are on `main`, that the version is
`MAJOR.MINOR.PATCH` and not a SNAPSHOT, that the tag is unused locally **and on
`origin`**, that `CHANGELOG.md` has a `## <version> — <date>` heading, and that
`docs/downloads.md` advertises this version.

Under `--dry-run` those same problems are downgraded to warnings so you still see
the full sequence on a work-in-progress tree; the run ends with either
`No blockers: a real run would go all the way through.` or a count of what would
stop it. The version argument is required in every mode — without it the script
prints the help and an error rather than silently doing nothing.

Then it sets `converterVersion`, runs `clean test :distTar :distZip` and asserts
the tarball name and every JAR manifest report the expected version, commits
`release: <version>`, tags `v<version>` **on that commit**, and finally commits
a bump to the next `-SNAPSHOT`.

| Option | Effect |
|--------|--------|
| `--next <version>` | Development version after the release. Default: next minor as `-SNAPSHOT` |
| `--push` | Push the branch and the tag to `origin` |
| `--dry-run` | Print the whole plan, change nothing. Readiness problems are reported as warnings instead of stopping the run, and the exit code is `1` if any were found |
| `--skip-build` | Skip build verification — faster, but the artifacts go unchecked |
| `--allow-branch` | Cut from a branch other than `main` |
| `--rename-unreleased` | Promote a `## Unreleased` heading to `## <version> — <today>` |
| `--manual` | Print the equivalent commands to run by hand, then exit |

Nothing is pushed without `--push`, and no command rewrites history. Without
`--push` the script prints both the push commands and the undo commands.

It is POSIX `sh` (verified against `dash`), depending only on `git`, `awk`,
`grep`, `cut`, `date` and `unzip`. The two file edits it makes — `converterVersion`
in `gradle.properties` and the optional CHANGELOG heading rename — go through a
read-and-rewrite helper rather than `sed -i`, whose syntax differs between GNU and
BSD/macOS. Each edit touches exactly the matching line and fails loudly if the
line isn't there.

!!! note "Development versions"
    The post-release SNAPSHOT bump identifies subsequent main builds as development
    versions. Tagged builds always take their artifact version from the tag.

## Doing it manually

To get the exact commands for a given version, with the file edits called out and
the next development version already worked out, ask the script:

```bash
scripts/release.sh 1.3.0 --manual
```

That prints and exits — it touches nothing. The output is generated from the same
values the automated path uses, so it cannot drift from what the script does. The
outline:

1. Add a `## <version> — <date>` heading in `CHANGELOG.md` above the entries this
   release contains. That file is published as the [Release Notes](../changelog.md)
   page, so it is what users read.
2. Set `converterVersion=<version>` in `gradle.properties`.
3. Update `docs/downloads.md`: the current-release block, the tarball name, the
   registry example and the Docker tag table.
4. Verify: `./gradlew clean test :distTar :distZip` — confirm
   `build/distributions/linked-archi-converters-<version>.tar` and
   `java -jar converter-bpmn/build/libs/bpmn2linkedarchi.jar --version`.
5. Commit, then `git tag -a v<version> -m "linked-archi-converters <version>"`.
6. `git push origin main && git push origin v<version>`.
7. Bump `converterVersion` to the next `-SNAPSHOT` and commit.

## What the GitHub tag workflow does

| Job | On tags |
|-----|---------|
| `build` | Validates documentation, runs all tests and checks both distributions |
| `image` | Builds and checks all eight CLIs, then publishes matching plain and v-prefixed GHCR tags |
| `release` | Publishes archives, JARs, checksums, source metadata and `IMAGE_REF` |
| `pages-build` / `pages-deploy` | Main only; updates development documentation and downloads |

Use a new patch version to correct a release. Keep published release tags and
assets unchanged. The custom GitLab configuration remains available for
self-hosted consumers; it is not the public publication workflow.

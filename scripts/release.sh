#!/bin/sh
#
# Cut a release of linked-archi-converters.
#
#   scripts/release.sh 1.2.0                 # prepare locally, print push commands
#   scripts/release.sh 1.2.0 --push          # ... and push branch + tag
#   scripts/release.sh 1.2.0 --dry-run       # show what would happen, change nothing
#   scripts/release.sh 1.2.0 --manual        # print the equivalent git commands, run nothing
#
# What it does, in order:
#   1. Sanity checks: clean tree, on the default branch, version well-formed,
#      tag not already used, CHANGELOG and downloads page updated for it.
#   2. Sets converterVersion in gradle.properties.
#   3. Verifies the build really produces that version (tarball name + every JAR
#      manifest), unless --skip-build.
#   4. Commits the release, then tags v<version> on that commit.
#   5. Bumps converterVersion to the next -SNAPSHOT and commits that, so
#      default-branch builds are identified as development snapshots.
#   6. Pushes only when asked (--push). Nothing here rewrites history.
#
# POSIX sh, no bashisms. External tools: git, awk, grep, cut, date, unzip.
# File edits are done with a read-and-rewrite helper rather than `sed -i`, whose
# syntax differs between GNU and BSD/macOS.
#
set -eu

# This script's absolute path, taken before the directory changes: usage() reads
# the header from it, so the script can be started from any working directory.
case "$0" in /*) SELF="$0" ;; *) SELF="$PWD/$0" ;; esac
DIR="$(cd "$(dirname "$SELF")/.." && pwd)"
cd "$DIR"

DEFAULT_BRANCH="main"
VERSION=""
NEXT=""
PUSH=false
DRY_RUN=false
SKIP_BUILD=false
ALLOW_BRANCH=false
RENAME_UNRELEASED=false
MANUAL=false
BLOCKERS=0

die()  { printf '\033[31merror:\033[0m %s\n' "$*" >&2; exit 1; }
warn() { printf '\033[33mwarn:\033[0m %s\n' "$*" >&2; }
step() { printf '\033[36m▸\033[0m %s\n' "$*"; }
run()  { if $DRY_RUN; then printf '  would run: %s\n' "$*"; else eval "$@"; fi; }

# A release-readiness problem: fatal on a real run, but only a warning under
# --dry-run, so planning still shows the whole sequence on a work-in-progress
# tree instead of stopping at the first complaint.
blocker() {
  if $DRY_RUN; then
    warn "$*"
    BLOCKERS=$((BLOCKERS + 1))
  else
    die "$*"
  fi
}

# ── In-place file edits, without sed -i or perl ───────────────────
# Read the file line by line, write the result next to it, then move it back.
# `|| [ -n "$line" ]` keeps a final line that has no trailing newline.

# set_property <file> <key> <value>
set_property() {
  sp_file="$1"; sp_key="$2"; sp_value="$3"
  sp_tmp="$sp_file.release.$$"
  sp_found=0
  while IFS= read -r sp_line || [ -n "$sp_line" ]; do
    case "$sp_line" in
      "$sp_key"=*) printf '%s\n' "$sp_key=$sp_value"; sp_found=1 ;;
      *)           printf '%s\n' "$sp_line" ;;
    esac
  done < "$sp_file" > "$sp_tmp"
  if [ "$sp_found" -eq 0 ]; then
    rm -f "$sp_tmp"
    die "no '$sp_key=' line found in $sp_file"
  fi
  mv "$sp_tmp" "$sp_file"
}

# replace_first_line <file> <line-prefix> <replacement>
# Returns 1 when the prefix was not found, so callers can fail loudly instead of
# silently doing nothing.
replace_first_line() {
  rf_file="$1"; rf_match="$2"; rf_new="$3"
  rf_tmp="$rf_file.release.$$"
  rf_done=0
  while IFS= read -r rf_line || [ -n "$rf_line" ]; do
    if [ "$rf_done" -eq 0 ]; then
      case "$rf_line" in
        "$rf_match"*) printf '%s\n' "$rf_new"; rf_done=1; continue ;;
      esac
    fi
    printf '%s\n' "$rf_line"
  done < "$rf_file" > "$rf_tmp"
  if [ "$rf_done" -eq 0 ]; then
    rm -f "$rf_tmp"
    return 1
  fi
  mv "$rf_tmp" "$rf_file"
}

usage() {
  # The header comment block, minus the shebang, is the usage text.
  awk 'NR>2 { if (/^#/) { sub(/^# ?/, ""); print } else { exit } }' "$SELF"
  cat <<'EOF'

Options:
  --next <version>       Development version after the release.
                         Default: <minor+1>.0-SNAPSHOT of the released version.
  --push                 Push the release branch and the tag to origin.
  --dry-run              Print the actions without touching anything.
  --manual               Print the equivalent commands to run by hand, then exit.
                         Generated from the same values the script would use, so
                         it cannot drift from what the script does.
  --skip-build           Skip the Gradle build verification (faster, less safe).
  --allow-branch         Allow cutting from a branch other than the default one.
  --rename-unreleased    Rewrite a '## Unreleased' CHANGELOG heading to
                         '## <version> — <today>' instead of requiring it upfront.
  -h, --help             This help.
EOF
}

# ── Arguments ─────────────────────────────────────────────────────
while [ $# -gt 0 ]; do
  case "$1" in
    --next)              NEXT="${2:-}"; shift 2 ;;
    --push)              PUSH=true; shift ;;
    --dry-run)           DRY_RUN=true; shift ;;
    --manual)            MANUAL=true; shift ;;
    --skip-build)        SKIP_BUILD=true; shift ;;
    --allow-branch)      ALLOW_BRANCH=true; shift ;;
    --rename-unreleased) RENAME_UNRELEASED=true; shift ;;
    -h|--help)           usage; exit 0 ;;
    -*)                  die "unknown option: $1 (see --help)" ;;
    *)
      [ -z "$VERSION" ] || die "unexpected argument: $1"
      VERSION="$1"; shift ;;
  esac
done

if [ -z "$VERSION" ]; then
  # Say why nothing happened — dumping the help alone reads like a no-op.
  HINT="scripts/release.sh 1.2.0"
  if $DRY_RUN; then HINT="$HINT --dry-run"; fi
  if $MANUAL;  then HINT="$HINT --manual";  fi
  usage >&2
  echo >&2
  die "the version to release is a required argument, e.g. $HINT"
fi

# Accept v1.2.0 as a convenience, but work with the plain version everywhere:
# that is what the tarball, the JAR manifests and the package path use.
VERSION="${VERSION#v}"
case "$VERSION" in
  *-SNAPSHOT) die "refusing to release a SNAPSHOT version: $VERSION" ;;
esac
printf '%s' "$VERSION" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$' \
  || die "version must be MAJOR.MINOR.PATCH (got '$VERSION')"

if [ -z "$NEXT" ]; then
  MAJOR="${VERSION%%.*}"
  MINOR="$(printf '%s' "$VERSION" | cut -d. -f2)"
  NEXT="${MAJOR}.$((MINOR + 1)).0-SNAPSHOT"
fi

TAG="v$VERSION"
TODAY="$(date +%Y-%m-%d)"

# ── --manual: print the hand-run equivalent, change nothing ───────
# Generated from the same VERSION / NEXT / TAG values the automated path uses,
# so the two can never disagree.
if $MANUAL; then
  BRANCH="$(git rev-parse --abbrev-ref HEAD 2>/dev/null || printf '%s' "$DEFAULT_BRANCH")"
  cat <<EOF
Manual equivalent for $VERSION — nothing has been run.

# 1. Edit CHANGELOG.md: add this heading above the entries for this release.
#    The file is published as the Release Notes page, so it is what users read.
#
#      ## $VERSION — $TODAY
#
# 2. Edit docs/downloads.md: current-release block, tarball name, registry
#    example and Docker tag table → $VERSION

# 3. Edit gradle.properties — this one line drives the tarball name, the JAR
#    manifests and therefore every CLI's --version:
#
#      converterVersion=$VERSION

# 4. Verify the artifacts really carry it
./gradlew clean test :distTar :distZip
sh scripts/check-distributions.sh $VERSION

# 5. Commit the release, then tag that commit
git add gradle.properties CHANGELOG.md docs/downloads.md
git commit -m 'release: $VERSION'
git tag -a $TAG -m 'linked-archi-converters $VERSION'

# 6. Push the branch first, then the tag (the tag pipeline publishes the release)
git push origin $BRANCH
git push origin $TAG

# 7. Reopen development, or every later merge to $BRANCH republishes over $VERSION.
#    Edit gradle.properties again:
#
#      converterVersion=$NEXT
#
git commit -am 'chore: begin $NEXT development'
git push origin $BRANCH

# Undo, as long as nothing has been pushed yet
git tag -d $TAG && git reset --hard origin/$BRANCH
EOF
  exit 0
fi

# ── Sanity checks ─────────────────────────────────────────────────
step "Checking repository state"

git rev-parse --git-dir >/dev/null 2>&1 || die "not a git repository: $DIR"

BRANCH="$(git rev-parse --abbrev-ref HEAD)"
echo "  branch: $BRANCH"
if [ "$BRANCH" != "$DEFAULT_BRANCH" ] && ! $ALLOW_BRANCH; then
  blocker "on branch '$BRANCH', expected '$DEFAULT_BRANCH' (use --allow-branch to override)"
fi

if [ -n "$(git status --porcelain)" ]; then
  git status --short >&2
  blocker "working tree is not clean — commit or stash first"
else
  echo "  working tree: clean"
fi

if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
  blocker "tag $TAG already exists locally"
fi
REMOTE_TAG=$(git ls-remote --tags origin "refs/tags/$TAG") \
  || die "cannot inspect release tags on origin — check the remote and authentication"
if [ -n "$REMOTE_TAG" ]; then
  blocker "tag $TAG already exists on origin — releases are immutable, pick a new version"
fi

# ── CHANGELOG ─────────────────────────────────────────────────────
step "Checking CHANGELOG.md"

CHANGELOG_HEADING="## $VERSION — $TODAY"
if grep -Fq "## $VERSION — " CHANGELOG.md; then
  echo "  found: $(grep -F "## $VERSION — " CHANGELOG.md | head -n1)"
elif $RENAME_UNRELEASED && grep -Eq '^## Unreleased' CHANGELOG.md; then
  step "Renaming '## Unreleased' to '$CHANGELOG_HEADING'"
  if $DRY_RUN; then
    printf '  would rewrite the first '\''## Unreleased'\'' line in CHANGELOG.md\n'
  else
    replace_first_line CHANGELOG.md '## Unreleased' "$CHANGELOG_HEADING" \
      || die "no '## Unreleased' line in CHANGELOG.md after all — fix the heading by hand"
    grep -Fq "$CHANGELOG_HEADING" CHANGELOG.md \
      || die "the CHANGELOG rename did not apply — fix the heading by hand"
  fi
else
  blocker "CHANGELOG.md has no '## $VERSION — <date>' heading.
  Add one above this release's entries, or pass --rename-unreleased to promote
  the '## Unreleased' section. The file is published as the Release Notes page,
  so this is what users will read."
fi

# ── Downloads page ────────────────────────────────────────────────
step "Checking docs/downloads.md"

if grep -Fq "## Current release — $VERSION" docs/downloads.md; then
  echo "  found: current release block for $VERSION"
else
  blocker "docs/downloads.md still advertises a different version.
  Update the 'Current release' block, the tarball name, the registry example and
  the Docker tag table to $VERSION — that page is where people look for the
  artifacts, so a stale version there defeats the release."
fi

# ── Version bump ──────────────────────────────────────────────────
CURRENT="$(grep -E '^converterVersion=' gradle.properties | cut -d= -f2)"
step "Setting converterVersion: $CURRENT → $VERSION"
if [ "$CURRENT" = "$VERSION" ]; then
  echo "  already $VERSION"
elif $DRY_RUN; then
  echo "  would set converterVersion=$VERSION in gradle.properties"
else
  set_property gradle.properties converterVersion "$VERSION"
fi

# ── Build verification ────────────────────────────────────────────
if $SKIP_BUILD; then
  warn "skipping build verification (--skip-build)"
else
  step "Verifying the build produces $VERSION (needs a Java 25 toolchain)"
  run "./gradlew clean test :distTar :distZip -q"

  run "sh scripts/check-distributions.sh '$VERSION'"
fi

# ── Commit + tag ──────────────────────────────────────────────────
step "Committing the release"
if [ -n "$(git status --porcelain)" ]; then
  run "git add gradle.properties CHANGELOG.md docs/downloads.md"
  run "git commit -m 'release: $VERSION'"
elif $DRY_RUN && [ "$CURRENT" != "$VERSION" ]; then
  # A real run would have written the version bump, so it would have a commit to make.
  echo "  would commit the version bump to $VERSION"
else
  echo "  nothing to commit — release files are already committed"
fi

step "Tagging $TAG"
run "git tag -a '$TAG' -m 'linked-archi-converters $VERSION'"

# ── Post-release development version ──────────────────────────────
step "Opening development on $NEXT"
if $DRY_RUN; then
  echo "  would set converterVersion=$NEXT in gradle.properties"
else
  set_property gradle.properties converterVersion "$NEXT"
fi
run "git add gradle.properties"
run "git commit -m 'chore: begin $NEXT development'"

# ── Push ──────────────────────────────────────────────────────────
if $PUSH; then
  step "Pushing $BRANCH and $TAG to origin"
  run "git push origin '$BRANCH'"
  run "git push origin '$TAG'"
fi

# ── Outcome ───────────────────────────────────────────────────────
if $DRY_RUN; then
  echo
  echo "Dry run — nothing was changed."
  if [ "$BLOCKERS" -gt 0 ]; then
    printf '%s blocker(s) above would stop a real run at the first one.\n' "$BLOCKERS"
    exit 1
  fi
  echo "No blockers: a real run would go all the way through."
  exit 0
fi

if $PUSH; then
  cat <<EOF

Pushed. The tag pipeline publishes:
  - GitHub Release         $TAG
  - distribution           linked-archi-converters-$VERSION.tar and .zip
  - all eight JARs, checksums and source metadata
  - GHCR image tags        :$VERSION and :$TAG
  - IMAGE_REF containing the published container digest
EOF
else
  cat <<EOF

Prepared locally. Nothing has been pushed. Review with:

  git log --oneline -3
  git show $TAG --stat

Then push:

  git push origin $BRANCH
  git push origin $TAG

To undo instead:

  git tag -d $TAG && git reset --hard origin/$BRANCH
EOF
fi

#!/bin/sh
# Verify the actual release archives with the Java runtime on PATH.
set -eu

if [ "$#" -lt 1 ] || [ "$#" -gt 2 ]; then
    printf 'Usage: %s VERSION [ARCHIVE_DIR]\n' "$0" >&2
    exit 2
fi

version=$1
archive_dir=${2:-build/distributions}
bundle_name="linked-archi-converters-$version"
launcher_dir="$(cd "$(dirname "$0")/../dist/bin" && pwd)"
scratch="$(mktemp -d)"
trap 'rm -rf -- "$scratch"' EXIT

for format in tar zip; do
    archive="$archive_dir/$bundle_name.$format"
    extract_dir="$scratch/$format"
    mkdir "$extract_dir"
    case "$format" in
        tar) tar -xf "$archive" -C "$extract_dir" ;;
        zip) unzip -q "$archive" -d "$extract_dir" ;;
    esac
    bundle="$extract_dir/$bundle_name"
    test -s "$bundle/LICENSE"
    test -s "$bundle/NOTICE"
    test -s "$bundle/third-party/DEPENDENCIES.md"
    test -s "$bundle/third-party/OMG-BPMN-NOTICE.txt"

    for launcher in "$launcher_dir"/*; do
        name=${launcher##*/}
        installed="$bundle/bin/$name"
        jar="$bundle/lib/$name.jar"
        if [ ! -f "$jar" ] || [ ! -x "$installed" ]; then
            printf '%s is missing the %s executable or its JAR\n' "$archive" "$name" >&2
            exit 1
        fi
        unzip -p "$jar" META-INF/linked-archi-converters/LICENSE >/dev/null
        unzip -p "$jar" META-INF/linked-archi-converters/NOTICE >/dev/null
        unzip -p "$jar" META-INF/linked-archi-converters/third-party/DEPENDENCIES.md >/dev/null
        "$installed" --help >/dev/null
        actual="$("$installed" --version)"
        if [ "$actual" != "$name $version" ]; then
            printf '%s in %s reported %s, expected %s\n' "$name" "$archive" "$actual" "$version" >&2
            exit 1
        fi
        printf '%s %s\n' "$format" "$actual"
    done
done

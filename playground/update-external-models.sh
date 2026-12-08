#!/bin/bash
# Refresh both Open Group reference models, or the one named on the command line.

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"

download_model() (
  local_name="$1"
  upstream_name="$2"
  target="$DIR/archimate/$local_name.xml"
  partial="$(mktemp "$target.XXXXXX")"
  trap 'rm -f -- "$partial"' EXIT
  echo "Downloading $upstream_name from The Open Group"
  curl --fail --location --silent --show-error \
    "https://www.opengroup.org/xsd/archimate/examples/Case_Studies/$upstream_name.xml" \
    -o "$partial"
  if ! grep -q '<model ' "$partial"; then
    printf 'Expected ArchiMate Exchange XML for %s\n' "$upstream_name" >&2
    exit 1
  fi
  mv "$partial" "$target"
)

case "$#:${1:-}" in
  0:)
    download_model archisurance Archisurance
    download_model archimetal ArchiMetal
    ;;
  1:archisurance) download_model archisurance Archisurance ;;
  1:archimetal) download_model archimetal ArchiMetal ;;
  *)
    printf 'Usage: %s [archisurance|archimetal]\n' "$0" >&2
    exit 2
    ;;
esac

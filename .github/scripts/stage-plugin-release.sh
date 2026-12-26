#!/usr/bin/env bash
# Stages the plugin jar and the release notes of a run of the plugin release workflow, in the root of the checkout
# of the plugin.
#
# Reads CHANGELOG.md and these variables:
#   VERSION   the version of the release
#   JAR       the path of the plugin jar relative to the checkout, in which {version} stands for VERSION
#   STAGING   the directory that receives files/<jar file name> and notes.md
#
# Writes the section of VERSION in CHANGELOG.md, the lines after its "## [VERSION]" heading up to the next
# "## [" heading, to notes.md, which is empty when CHANGELOG.md is missing or has no such section. Exits 1 and
# stages nothing when VERSION or JAR is empty, when JAR is an absolute path or holds a .. segment, and when no
# file exists at JAR.
set -euo pipefail
if [ -z "${VERSION:-}" ] || [ -z "${JAR:-}" ]; then
  echo "::error::VERSION and JAR must both be set."
  exit 1
fi
JAR_PATH="${JAR//\{version\}/$VERSION}"
case "/$JAR_PATH/" in
  //* | /[A-Za-z]:* | */../*)
    echo "::error::The jar path $JAR_PATH must be relative to the checkout and hold no .. segment."
    exit 1
    ;;
esac
if [ ! -f "$JAR_PATH" ]; then
  echo "::error::The build made no file $JAR_PATH. Set the jar input to the path of the plugin jar."
  exit 1
fi
rm -rf "$STAGING"
mkdir -p "$STAGING/files"
cp "$JAR_PATH" "$STAGING/files/"
if [ -f CHANGELOG.md ]; then
  awk -v v="$VERSION" '
    index($0, "## [" v "]") == 1 {f=1; next}
    /^## \[/ {f=0}
    f
  ' CHANGELOG.md > "$STAGING/notes.md"
else
  : > "$STAGING/notes.md"
fi
echo "Staged $JAR_PATH as $STAGING/files/$(basename "$JAR_PATH")."
if [ ! -s "$STAGING/notes.md" ]; then
  echo "::notice::CHANGELOG.md has no section for $VERSION; the GitHub Release generates its notes."
fi

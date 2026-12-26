#!/usr/bin/env bash
# Creates the GitHub Release of a run of the plugin release workflow, with the files the stage script staged.
#
# Reads these variables:
#   TAG                 the tag of the release, which must already exist on GitHub
#   VERSION             the version of the release; the release is titled v<VERSION>
#   STAGING             the directory that holds files/ and notes.md
#   GITHUB_REPOSITORY   the repository, as <owner>/<name>
#   GH_TOKEN            the token gh sends
#
# Uses notes.md as the release notes when it is not empty and lets GitHub generate them otherwise, and attaches
# every file in files/. Exits 1 when files/ holds no file, and with the exit code of gh when gh fails.
set -euo pipefail
shopt -s nullglob
FILES=("$STAGING"/files/*)
if [ "${#FILES[@]}" -eq 0 ]; then
  echo "::error::$STAGING/files holds no file to attach to the release $TAG."
  exit 1
fi
if [ -s "$STAGING/notes.md" ]; then
  NOTES=(--notes-file "$STAGING/notes.md")
else
  NOTES=(--generate-notes)
fi
gh release create "$TAG" --repo "$GITHUB_REPOSITORY" --verify-tag --title "v${VERSION}" "${NOTES[@]}" "${FILES[@]}"

#!/usr/bin/env bash
# Tells the snapshot job of the CI workflow whether to publish, in the root of the checkout.
#
# Reads the version line of gradle.properties and these variables:
#   ALAZSO_REPO_USER    the user of repo.alaz.so, empty when the secret is not set
#   ALAZSO_REPO_TOKEN   the token of repo.alaz.so, empty when the secret is not set
#   GITHUB_OUTPUT       the file that receives the line publish=true or publish=false
#
# Writes publish=true for a version that ends in -SNAPSHOT when both credentials are set, and publish=false for
# a version without the suffix and for a snapshot version without credentials. Exits 1 and writes nothing to
# GITHUB_OUTPUT when gradle.properties has no version, when the version holds a space or a tab, and when the
# suffix is not in upper case. Gradle keeps a space or a tab at the end of the version, and it reads only the
# upper case suffix as a snapshot when it resolves a module.
set -euo pipefail
VERSION="$(sed -n 's/^version=//p' gradle.properties | tr -d '\r')"
if [ -z "$VERSION" ]; then
  echo "::error::Could not read version from gradle.properties."
  exit 1
fi
if [[ "$VERSION" =~ [[:space:]] ]]; then
  echo "::error::The version line of gradle.properties holds whitespace: [$VERSION]. Remove it."
  exit 1
fi
if [[ "${VERSION^^}" != *-SNAPSHOT ]]; then
  echo "::notice::$VERSION is not a snapshot; the Release workflow publishes it from its tag."
  echo "publish=false" >> "$GITHUB_OUTPUT"
elif [[ "$VERSION" != *-SNAPSHOT ]]; then
  echo "::error::$VERSION is published nowhere: write its suffix as -SNAPSHOT in upper case."
  exit 1
elif [ -z "${ALAZSO_REPO_USER:-}" ] || [ -z "${ALAZSO_REPO_TOKEN:-}" ]; then
  echo "::notice::ALAZSO_REPO_USER or ALAZSO_REPO_TOKEN is not set; $VERSION is not published."
  echo "publish=false" >> "$GITHUB_OUTPUT"
else
  echo "publish=true" >> "$GITHUB_OUTPUT"
fi

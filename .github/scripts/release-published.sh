#!/usr/bin/env bash
# Tells the Release workflow whether the GitHub Release of a tag exists.
#
# Reads these variables:
#   TAG                 the tag of the release
#   GITHUB_REPOSITORY   the repository, as <owner>/<name>
#   GITHUB_OUTPUT       the file that receives the line skip=true or skip=false
#   GH_TOKEN            the token gh sends
#
# Asks the GraphQL API for the release of the tag in one request: skip=true when the answer has a release and
# skip=false when it has none. Exits 1 and writes nothing to GITHUB_OUTPUT when gh fails or prints anything
# else, so a rate limit, a server error and a refused token are not read as a missing release.
set -euo pipefail
QUERY='query($owner: String!, $name: String!, $tag: String!) {
  repository(owner: $owner, name: $name) { release(tagName: $tag) { tagName } }
}'
if ! ANSWER="$(gh api graphql -f owner="${GITHUB_REPOSITORY%%/*}" -f name="${GITHUB_REPOSITORY#*/}" \
  -f tag="$TAG" -f query="$QUERY" --jq '.data.repository.release != null')"; then
  echo "Could not ask GitHub whether the release $TAG exists; run the workflow again." >&2
  exit 1
fi
case "$(printf '%s' "$ANSWER" | tr -d '[:space:]')" in
  true)
    echo "Release $TAG is already published; skipping."
    echo "skip=true" >> "$GITHUB_OUTPUT"
    ;;
  false)
    echo "skip=false" >> "$GITHUB_OUTPUT"
    ;;
  *)
    echo "GitHub gave no yes or no for the release $TAG: $ANSWER" >&2
    exit 1
    ;;
esac

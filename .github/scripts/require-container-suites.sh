#!/usr/bin/env bash
# Fails when a database container suite of taffy-storage did not run, in the root of a checkout after a build.
#
# Reads the JUnit XML result of MySqlStorageTest, MariaDbStorageTest, PostgresStorageTest and SslModesTest under
# taffy-storage/build/test-results. Without Docker each of these suites reports every test as skipped and the
# build still passes. Exits 1 when a result file is missing, or when its testsuite element counts no test or
# counts every test as skipped.
set -euo pipefail
RESULTS="taffy-storage/build/test-results"
FAILED=0
for SUITE in test/MySqlStorageTest test/MariaDbStorageTest test/PostgresStorageTest sslTest/SslModesTest; do
  NAME="${SUITE#*/}"
  FILE="${RESULTS}/${SUITE%%/*}/TEST-so.alaz.taffy.storage.${NAME}.xml"
  if [ ! -f "$FILE" ]; then
    echo "::error::$NAME did not run: $FILE does not exist."
    FAILED=1
    continue
  fi
  ELEMENT="$(grep -m 1 '<testsuite ' "$FILE" || true)"
  TESTS="$(sed -n 's/.* tests="\([0-9][0-9]*\)".*/\1/p' <<<"$ELEMENT")"
  SKIPPED="$(sed -n 's/.* skipped="\([0-9][0-9]*\)".*/\1/p' <<<"$ELEMENT")"
  if [ -z "$TESTS" ] || [ -z "$SKIPPED" ]; then
    echo "::error::$NAME did not run: $FILE has no testsuite element with tests and skipped counts."
    FAILED=1
  elif [ "$TESTS" -eq 0 ] || [ "$SKIPPED" -ge "$TESTS" ]; then
    echo "::error::$NAME did not run: $SKIPPED of its $TESTS tests were skipped. The runner needs Docker."
    FAILED=1
  else
    echo "$NAME ran $((TESTS - SKIPPED)) of its $TESTS tests."
  fi
done
exit "$FAILED"

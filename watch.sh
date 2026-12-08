#!/usr/bin/env bash
# Runs the unit tests, then re-runs them on every source change.
#
# Gradle's own continuous build does the watching (`-t`), inside the same
# container the normal build uses — so the tests run against exactly the
# toolchain CI will use, not whatever happens to be installed locally.
#
# The suite is pure JVM and its fixtures are built in memory, so a full cycle
# stays in the low seconds. That is what makes leaving this running bearable.
#
#   ./watch.sh                 # every app
#   ./watch.sh libris-infernem # one app
#   ./watch.sh libris-infernem --tests '*FilenameParser*'
#
set -euo pipefail
cd "$(dirname "$0")"

app="${1:-}"
[ $# -gt 0 ] && shift || true

# -t is Gradle's continuous build. SKIP_IMAGE_BUILD keeps the container image
# as it is: rebuilding it on every cycle would defeat the point.
SKIP_IMAGE_BUILD=1 BUILD_TASK="-t testDebugUnitTest $*" exec ./build.sh $app

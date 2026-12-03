#!/usr/bin/env sh
# DeskClock keeps the launcher in-repo; GitHub Actions provisions Gradle 8.9.
set -eu
if command -v gradle >/dev/null 2>&1; then
  exec gradle "$@"
fi
echo "Gradle was not found. Install Gradle 8.9 or run the supplied GitHub Actions workflow." >&2
exit 1

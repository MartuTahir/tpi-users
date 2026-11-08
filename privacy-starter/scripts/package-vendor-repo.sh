#!/usr/bin/env bash
# Builds privacy-starter from the current (tagged) commit and lays it out as a file-based Maven
# repository that consumer repos check in under .mvn/tpi-libs/ (same mechanism as authz-starter).
# A single jar serves Spring Boot 3 and 4 consumers: it has no Spring dependency and its contract test
# runs against Jackson 2 and Jackson 3.
set -euo pipefail

cd "$(dirname "$0")/.."
MVN="${MVN:-../mvnw}"
OUT="$PWD/target/tpi-libs"
# Git Bash on Windows hands Maven a /c/... path it cannot read; use the mixed form there.
if command -v cygpath >/dev/null 2>&1; then OUT_URL="file:///$(cygpath -m "$OUT")"; else OUT_URL="file://$OUT"; fi

project_value() {
  "$MVN" -q -DforceStdout -Dexpression="$1" help:evaluate -f "$2"
}

VERSION="$(project_value project.version pom.xml)"
if [[ ! "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "Refusing to vendor a non-release version: $VERSION" >&2
  exit 1
fi
if [[ -n "$(git status --porcelain -- . 2>/dev/null)" && -z "${ALLOW_DIRTY:-}" ]]; then
  echo "Working tree of privacy-starter is dirty; commit first" >&2
  exit 1
fi

"$MVN" -B -f pom.xml clean verify

rm -rf "$OUT"
mkdir -p "$OUT"
"$MVN" -B -q deploy:deploy-file \
  -Dfile="target/privacy-starter-$VERSION.jar" \
  -DpomFile=pom.xml \
  -Durl="$OUT_URL" \
  -DrepositoryId=tpi-libs

(cd "$OUT" && find . -type f \( -name '*.jar' -o -name '*.pom' \) | sort | xargs sha256sum > SHA256SUMS)
echo "Vendor repository ready at $OUT (version $VERSION)"

#!/usr/bin/env bash
# Builds authz-starter and authz-starter-boot3 from the current (tagged) commit and lays them
# out as a file-based Maven repository that consumer repos check in under .mvn/tpi-libs/.
set -euo pipefail

cd "$(dirname "$0")/.."
MVN="${MVN:-../mvnw}"
OUT="$PWD/target/tpi-libs"

project_value() {
  "$MVN" -q -DforceStdout -Dexpression="$1" help:evaluate -f "$2"
}

VERSION="$(project_value project.version pom.xml)"
if [[ ! "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "Refusing to vendor a non-release version: $VERSION" >&2
  exit 1
fi
if [[ "$(project_value project.version boot3/pom.xml)" != "$VERSION" ]]; then
  echo "authz-starter and authz-starter-boot3 versions differ" >&2
  exit 1
fi
if [[ -n "$(git status --porcelain -- . 2>/dev/null)" && -z "${ALLOW_DIRTY:-}" ]]; then
  echo "Working tree of authz-starter is dirty; commit first" >&2
  exit 1
fi

"$MVN" -B -f pom.xml clean verify
"$MVN" -B -f boot3/pom.xml clean verify

rm -rf "$OUT"
mkdir -p "$OUT"
for module in . boot3; do
  artifact="$(project_value project.artifactId "$module/pom.xml")"
  "$MVN" -B -q deploy:deploy-file \
    -Dfile="$module/target/$artifact-$VERSION.jar" \
    -DpomFile="$module/pom.xml" \
    -Durl="file://$OUT" \
    -DrepositoryId=tpi-libs
done

(cd "$OUT" && find . -type f \( -name '*.jar' -o -name '*.pom' \) | sort | xargs sha256sum > SHA256SUMS)
echo "Vendor repository ready at $OUT (version $VERSION)"

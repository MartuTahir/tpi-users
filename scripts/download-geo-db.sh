#!/usr/bin/env bash
# Downloads the DB-IP "IP to City Lite" database (HU #4068) to ./geo-data.
#
# The service downloads and renews this database by itself (see the README), so
# you normally do NOT need this script. It is for a machine that runs with
# APP_GEO_AUTO_DOWNLOAD=false. Without
# the file the service starts and works as always, with the location left empty.
# The test suite does NOT need it either.
#
# The file is ~120 MB compressed and is published once a month. It is NOT
# committed: geo-data/ is git-ignored. To update it, run this script again.
#
# Licensed CC-BY 4.0: the attribution "IP Geolocation by DB-IP"
# (https://db-ip.com) must be kept in the docs and next to any displayed location.
#
# Usage: ./scripts/download-geo-db.sh [YYYY-MM]   (default: the current month)
set -euo pipefail

MONTH="${1:-$(date -u +%Y-%m)}"
TARGET_DIR="geo-data"
TARGET="${TARGET_DIR}/dbip-city-lite.mmdb"
URL="https://download.db-ip.com/free/dbip-city-lite-${MONTH}.mmdb.gz"

mkdir -p "${TARGET_DIR}"

echo "Downloading ${URL}"
if ! curl --fail --location --progress-bar "${URL}" --output "${TARGET}.gz"; then
  echo "Download failed. The month may not be published yet: try the previous one," >&2
  echo "e.g. ./scripts/download-geo-db.sh 2026-09" >&2
  rm -f "${TARGET}.gz"
  exit 1
fi

gunzip --force "${TARGET}.gz"
echo "Ready: ${TARGET}"
echo "Point the service at it with: APP_GEO_DATABASE_PATH=$(pwd)/${TARGET}"

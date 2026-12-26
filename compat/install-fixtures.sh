#!/usr/bin/env bash
# Adds a release to the compatibility fixtures. A file is stored only when it differs from what the release before it wrote.
# Usage: compat/install-fixtures.sh X.Y.Z   (after: cd compat/generator && mvn -Dddk.version=X.Y.Z compile exec:java)
set -euo pipefail
VERSION=${1:?usage: compat/install-fixtures.sh X.Y.Z}
cd "$(dirname "$0")"
FROM="generator/target/compat/$VERSION"
TO="shared/resources/compat"
[ -d "$FROM" ] || { echo "No generated fixtures in $FROM; run the generator with -Dddk.version=$VERSION first" >&2; exit 1; }
! grep -qxF "$VERSION" "$TO/releases.txt" || { echo "$VERSION is already listed; fixtures of a release are not regenerated" >&2; exit 1; }

# Generations and event IDs are random, so they do not count as a difference
comparable() { sed -E 's/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/UUID/g' "$1"; }

for name in rocketmq-message.json outbox-publication.json processed-message-table.json projection-pending-table.sql redis.json lock-key.txt \
        concurrency-keys.json; do
    [ -f "$FROM/$name" ] || { echo "The generator did not write $name" >&2; exit 1; }
    latest=""
    while read -r release; do
        [ ! -f "$TO/$release/$name" ] || latest="$TO/$release/$name"
    done < "$TO/releases.txt"
    if [ -n "$latest" ] && [ "$(comparable "$latest")" = "$(comparable "$FROM/$name")" ]; then
        echo "  $name: as in $latest"
    else
        mkdir -p "$TO/$VERSION"
        cp "$FROM/$name" "$TO/$VERSION/$name"
        echo "  $name: DIFFERS, stored for $VERSION"
    fi
done
echo "$VERSION" >> "$TO/releases.txt"

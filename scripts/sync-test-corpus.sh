#!/usr/bin/env bash
# Copy the shared Lectio test corpus into the unit-test resources (plain
# vendored copy, no submodule) and stamp it. Usage:
#   scripts/sync-test-corpus.sh [path/to/lectio-corpus]
#
# The stamp (test-corpus/VERSION) is the corpus' own format
# (lectio-corpus/tools/content-hash.ts): commit, dirty flag, and the sha256 of
# the sorted `sha256sum` listing of every vendored file. CorpusTest recomputes
# the hash, so a hand-edited fixture or a partial copy fails the build.
set -euo pipefail
src="$(cd "${1:-../lectio-corpus}" && pwd)"
dest="$(cd "$(dirname "$0")/.." && pwd)/app/src/test/resources/test-corpus"
test -f "$src/manifest.json" || { echo "no manifest.json in $src" >&2; exit 1; }

if command -v bun >/dev/null 2>&1 && test -f "$src/tools/vendor.ts"; then
  (cd "$src" && bun run ./tools/vendor.ts "$dest")
else
  rm -rf "$dest"
  mkdir -p "$dest"
  cp -R "$src/fixtures" "$src/goldens" "$dest/"
  cp "$src/manifest.json" "$src/SCHEMA.md" "$src/README.md" "$dest/"
  commit="$(git -C "$src" rev-parse HEAD 2>/dev/null || echo unknown)"
  dirty=false
  if [ "$commit" != unknown ] && [ -n "$(git -C "$src" status --porcelain -- fixtures goldens manifest.json SCHEMA.md README.md)" ]; then
    dirty=true
  fi
  hash="$(cd "$dest" && find . -type f ! -name VERSION | sed 's|^\./||' | LC_ALL=C sort | tr '\n' '\0' \
    | xargs -0 sha256sum | sha256sum | cut -d' ' -f1)"
  printf 'commit=%s\ndirty=%s\nsha256=%s\n' "$commit" "$dirty" "$hash" > "$dest/VERSION"
fi
echo "synced $(grep -c '"fixture"' "$dest/manifest.json") fixtures from $src"
cat "$dest/VERSION"

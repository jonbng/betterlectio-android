#!/bin/sh
# Checks that a minified release APK still carries every stable telemetry code
# (AppError.code values and the parser_run schema-2 vocabulary) as literal dex
# strings, so R8 renaming classes can never change what PostHog receives.
#
# Usage (after a release build, e.g. plan/tools/heavy ./gradlew :app:assembleRelease):
#   scripts/check-release-telemetry-codes.sh [path/to/app-release.apk]
set -eu

PROJECT_ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
APK=${1:-$(ls "$PROJECT_ROOT"/app/build/outputs/apk/release/*.apk 2>/dev/null | head -n 1)}
if [ -z "$APK" ] || [ ! -f "$APK" ]; then
  echo "error: no release APK found; build one first (./gradlew :app:assembleRelease)" >&2
  exit 1
fi

RESULT="$PROJECT_ROOT/app/src/main/java/dk/betterlectio/android/core/result/AppResult.kt"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT HUP INT TERM
unzip -q -o "$APK" 'classes*.dex' -d "$TMP"

python3 -I - "$TMP" "$RESULT" <<'EOF'
import glob, re, sys

dex_dir, result_src = sys.argv[1], sys.argv[2]
blob = b"".join(open(p, "rb").read() for p in sorted(glob.glob(dex_dir + "/classes*.dex")))
src = open(result_src, encoding="utf-8").read()
all_codes = re.search(r"ALL_CODES: Set<String> = setOf\((.*?)\)", src, re.S)
if not all_codes:
    sys.exit("error: AppError.ALL_CODES not found in AppResult.kt")
codes = re.findall(r'"([a-z_]+)"', all_codes.group(1))
wire = [
    "failure_code", "parser_run", "parser_run_schema", "rows_bucket", "native_rows_bucket",
    "sample_rate", "lectio_version", "$geoip_disable", "suspect_empty",
    "skema:week", "fravaer:oversigt", "fravaer:aarsager", "karakterer_no_columns",
]

def in_dex(s):
    b = s.encode()
    # A short dex string is stored as a one-byte ULEB128 length, the bytes and a NUL.
    return len(b) < 128 and (bytes([len(b)]) + b + b"\x00") in blob

missing = [s for s in codes + wire if not in_dex(s)]
if missing:
    sys.exit("error: missing from the release dex: " + ", ".join(missing))
print(f"ok: {len(codes)} AppError codes and {len(wire)} parser_run strings survive R8")
EOF

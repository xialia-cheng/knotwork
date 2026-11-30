#!/usr/bin/env bash
set -euo pipefail

# Reverse the order for the second block so neither version always runs first.
for stage in baseline-1 candidate-1 candidate-2 baseline-2; do
    variant="${stage%-*}"
    export BASELINE_APK="$RUNNER_TEMP/$variant.apk"
    export EVIDENCE="$RUNNER_TEMP/startup-comparison/$stage"
    export CAPTURE_TRACE=0
    if [[ "$stage" == *-2 ]]; then
        export CAPTURE_TRACE=1
    fi
    python3 .github/scripts/startup-comparison.py
done

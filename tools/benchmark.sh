#!/usr/bin/env bash
# Linux-only, no GPU devices, no reusable Gradle daemon, no game instance.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ ! -L build && ! -L build/verification && ! -L build/bench ]]
mkdir -p build/verification
out=$(mktemp -d build/verification/bench-XXXXXXXX)
trial=${out##*/}
printf 'Benchmark: %s\n' "$out"
cpus=$(python3 -I - <<'PY'
import os, pathlib
cpus = sorted(os.sched_getaffinity(0))
if len(cpus) < 8 or os.getloadavg()[0] > len(cpus) * 0.6:
    raise SystemExit('Not enough idle CPU capacity for an optional benchmark')
mem = pathlib.Path('/proc/meminfo').read_text().split('MemAvailable:')[1].split()[0]
if int(mem) < 16 * 1024 * 1024:
    raise SystemExit('Insufficient memory headroom')
print(','.join(map(str, cpus[-6:-4])))
PY
)
# Allow only the explicitly listed sizes. Every point uses its own JVM and new world.
tasks=()
if (( $# == 0 )); then set -- 16 64 256 1024; fi
for n in "$@"; do
    case $n in
        16|256) tasks+=("runBenchRoom$n" "runBenchExternal$n") ;;
        64|1024) tasks+=("runBenchExternal$n" "runBenchRoom$n") ;;
        *) printf 'Unknown benchmark size: %s\n' "$n" >&2; exit 2 ;;
    esac
done
log=$out/benchmark.log
if ! timeout -k 10 550 systemd-run --user --quiet --pipe --collect --wait --working-directory="$PWD" \
    -p MemoryMax=7G -p MemorySwapMax=0 -p TasksMax=300 -p Nice=19 -p IOSchedulingClass=idle \
    -p CPUAffinity="$cpus" -p RuntimeMaxSec=540 -p TimeoutStopSec=5 \
    --setenv=CUDA_VISIBLE_DEVICES= --setenv=NVIDIA_VISIBLE_DEVICES=void \
    --setenv=JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=2 --setenv=GRADLE_OPTS=-Dorg.gradle.daemon=false \
    --setenv=AW_MODS="${AW_MODS:-}" --setenv=AW_EXTRA_MODS="${AW_EXTRA_MODS:-}" \
    --setenv=GRADLE_BIN="${GRADLE_BIN:-}" --setenv=GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.cache/gradle}" \
    bwrap --bind / / --dev /dev --proc /proc --unsetenv DISPLAY --unsetenv WAYLAND_DISPLAY --die-with-parent \
    -- bash -ec '[[ ! -e /dev/dri && ! -e /dev/nvidiactl && $(nproc) -le 2 && $(ionice) == idle ]];
        exec tools/gradle.sh -Pbenchmark -Pminimal "$@"' bench "-Ptrial=$trial" "${tasks[@]}" > "$log" 2>&1; then
    printf 'FAIL: see %s\n' "$log" >&2
    exit 1
fi
[[ $(grep -c 'AW_BENCH verified' "$log") == "${#tasks[@]}" ]]
[[ $(grep -c 'All 1 required tests passed' "$log") == "${#tasks[@]}" ]]
grep 'AW_BENCH ' "$log"

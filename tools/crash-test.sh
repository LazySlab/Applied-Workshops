#!/usr/bin/env bash
# This is deliberately separate from normal restart tests. The first child JVM must halt without saving.
# With "cut" it halts after writing only some of the files, as when the power fails between two of them. With "final" it
# halts a while after the moves, when the world has gone on.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ ! -L build && ! -L build/aw-restart ]]
mkdir -p build/aw-restart
dir=$(mktemp -d build/aw-restart/crash-XXXXXXXX)
trial=${dir##*/}
printf 'Isolated crash trial: %s\n' "$dir"
touch "$dir/armed"
args=(-PgameTests -PcrashTest -Ptrial="$trial")
[[ -z ${1:-} ]] || args+=(-PcutTest="$1")
status=0
timeout -k 15 210 tools/gradle.sh "${args[@]}" runRestartSetup > "$dir/setup.log" 2>&1 || status=$?
if [[ $status != 1 ]] || ! grep -Fq "AW_CRASH_ARMED $trial processing=" "$dir/setup.log" ||
        ! grep -Fq 'non-zero exit value 86' "$dir/setup.log" || [[ ! -s $dir/world/aw-restart.txt ]]; then
    printf 'Expected intentional GameTest JVM exit 86, see %s/setup.log\n' "$dir" >&2
    exit 1
fi
printf 'Confirmed intentional JVM halt after save and further processing.\n'
if ! timeout -k 15 210 tools/gradle.sh "${args[@]}" runRestartVerify > "$dir/verify.log" 2>&1 ||
        ! grep -Fq 'All 1 required tests passed' "$dir/verify.log"; then
    printf 'Recovery failed, see %s/verify.log\n' "$dir" >&2
    exit 1
fi
sites=$(grep -Eo "AW_CRASH_ARMED $trial processing=[0-9]+" "$dir/setup.log" | tail -1 | sed 's/.*=//')
case ${1:-} in
    cut) printf 'PASS: %s machines and sets cut off in the middle of a move, each there exactly once. A new core works, and so does the room of a moved one.\n' "$sites" ;;
    final) printf 'PASS: %s machines and sets cut off after their moves were final, each as it was last. A new core works, and so does a moved one.\n' "$sites" ;;
    *) printf 'PASS: same room, machine and CPU job recovered; exactly one gravel.\n' ;;
esac

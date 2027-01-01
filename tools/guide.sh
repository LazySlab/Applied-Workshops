#!/usr/bin/env bash
# Opens our chapter of AE2's guide in a real client, off screen, and photographs every page in both languages.
#   tools/guide.sh            pages: prints the folder with the images and everything GuideME complained about;
#                             "tools/guide.sh pages en_us" does one language only, for two copies of the repository side by side
#   tools/guide.sh pictures   retakes the pictures of the core's screen that the pages show, after that screen changed
set -euo pipefail
cd "$(dirname "$0")/.."
mode=${1:-pages}
[[ $mode == pages || $mode == pictures ]] || { sed -n '2,5p' "$0" >&2; exit 2; }
mkdir -p -m 700 build/client-smoke
printf 'onboardAccessibility:false\nguiScale:2\nlang:zh_cn\nrenderDistance:4\nsimulationDistance:5\npauseOnLostFocus:false\n' > build/client-smoke/options.txt
log=build/guide-$mode.log
env -u WAYLAND_DISPLAY LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=4 ALSOFT_DRIVERS=null \
    timeout -k 30s 600s xvfb-run -a -s '-screen 0 1920x3600x24' tools/gradle.sh "-PclientSmoke=$mode" "-Planguages=${2:-zh_cn,en_us}" -Pextras runClient > "$log" 2>&1 || :
images=$(sed -n 's/.*AW_GUIDE_PASS //p' "$log")
[[ -n $images ]] || { printf 'FAIL, see %s\n' "$log"; exit 1; }
printf '%s\n' "$images"
if [[ $mode == pictures ]]; then
    cp -r "$images"/. src/main/resources/assets/appliedworkshops/ae2guide/
elif grep -E '(WARN|ERROR)\] \[gu\.' "$log" | grep -E 'PageCompiler|appliedworkshops' | sed 's/^[^:]*:[^:]*:[^ ]* //' | sort -u | grep .; then
    exit 1
fi

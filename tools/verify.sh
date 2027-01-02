#!/usr/bin/env bash
# Runs every required suite, or only the parts named on the command line. All worlds are throwaway ones under build/.
# Gradle profiles share compile outputs, so each part works in its own copy of this checkout and they run side by side.
#   AW_CPUS=72   pin the parts to CPUs, eight each, starting there    AW_SERIAL=1   one part at a time, all on the same eight
#   AW_CPUS=8-11,20-23   just these, for all parts alike
#   AW_LANES=4   so many servers share the tests of a channels part, on the same eight CPUs
#   AW_LANG=en_us  language of the client's screenshots
#   AW_MODS=dir  test against another pack's mods folder   AW_FORGE=1.20.1-47.4.10   and its Forge, once Gradle has it cached
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd -P)
cd "$root"
all=(channels-1 channels-0 channels-2 server-minimal restart crash cut final client-minimal client-extras package)
parts=("$@")
(( $# )) || parts=("${all[@]}")
lanes=${AW_LANES:-4}
[[ $lanes =~ ^[1-9][0-9]?$ ]] || { printf 'AW_LANES is a number of servers, not %s\n' "$lanes" >&2; exit 2; }
for part in "${parts[@]}"; do
    [[ " ${all[*]} " == *" $part "* ]] || { printf 'Unknown part %s. Parts: %s\n' "$part" "${all[*]}" >&2; exit 2; }
done
if [[ -L build ]]; then printf '%s\n' 'Refusing a symlinked build directory' >&2; exit 1; fi
mkdir -p build/verification
run=$root/$(mktemp -d build/verification/run-XXXXXXXX)
trial=${run##*/}
copies=${TMPDIR:-/tmp}/aw-verify-$(id -u)-$(printf %s "$root" | cksum | cut -d' ' -f1)
mkdir -p -m 700 "$copies"
printf 'Results: %s\n' "$run"

tests() { grep -h -E '^[[:space:]]*@GameTest\(' "$@" | wc -l; }
suites=src/gametest/java/dev/appliedworkshops
expected=$(( $(tests "$suites"/*Tests.java) - 1 )) # The restart suite has one entry in its own namespace.
minimal=$(tests "$suites"/{Asset,Placement,CoreActions,Supply,NetworkPower,Pickup,Rows,Card,Order,Access}Tests.java)

# A resource-limited unit when systemd is there; the command alone otherwise. Never the user's own display.
confined() {
    local cpus=$1; shift
    local limits=(-p MemoryMax=10G -p MemorySwapMax=0 -p Nice=19 -p IOSchedulingClass=idle -p TasksMax=600)
    [[ -z $cpus ]] || limits+=(-p "CPUAffinity=$cpus")
    local set=(CUDA_VISIBLE_DEVICES= LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=4 ALSOFT_DRIVERS=null
        JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=4 GRADLE_OPTS=-Dorg.gradle.daemon=false)
    if systemctl --user show-environment > /dev/null 2>&1; then
        # Closing the script must take the unit down with it, so the timeout sits inside.
        systemd-run --user --quiet --pipe --collect --wait "${limits[@]}" --working-directory="$PWD" \
            env -u DISPLAY -u WAYLAND_DISPLAY PATH="$PATH" HOME="$HOME" ${AW_MODS:+AW_MODS="$AW_MODS"} \
            ${AW_EXTRA_MODS:+AW_EXTRA_MODS="$AW_EXTRA_MODS"} ${AW_FORGE:+AW_FORGE="$AW_FORGE"} "${set[@]}" timeout -k 30s 2700s "$@"
    else
        env -u DISPLAY -u WAYLAND_DISPLAY "${set[@]}" timeout -k 30s 2700s nice -n 19 "$@"
    fi
}

# step <log name> <marker> <command…>: succeeds only if the command does and its log has the marker.
step() {
    local log=$run/$1.log marker=$2 cpus=$cpus; shift 2
    if confined "$cpus" "$@" > "$log" 2>&1 && grep -Eq "$marker" "$log"; then
        printf 'PASS %-15s %s\n' "$(basename "$log" .log)" "$(grep -E "$marker" "$log" | tail -1 | sed 's/^.*GameTestServer\]: //' | cut -c1-120)"
    else
        printf 'FAIL %s, see %s\n' "$(basename "$log" .log)" "$log"
        grep LogTestReporter "$log" | sed 's/^.*LogTestReporter\]: //' | cut -c1-220 || :
        grep -Ei 'error:|caused by:|exception in thread|failure message|^\* What|BUILD FAILED|IllegalState' "$log" | tail -12 | cut -c1-220 || :
        return 1
    fi
}

# mods <log name> <game directory>: adds which mods were there. This version only says so in its debug log.
mods() { grep -hoE 'PackInfo named mod:[a-z0-9_]+' "$2/logs/debug.log" | sort -u >> "$run/$1.log"; }

copy() {
    mkdir -p -m 700 "$copies/$1"
    # Hidden ones are deleted over there as well: a run that was cut off may have left a broken world behind.
    rsync -a --delete --exclude /.git --exclude /build/verification --filter 'hide /build/gametest*' --exclude /build/aw-restart \
        --exclude /build/bench --exclude '/build/client*' ./ "$copies/$1/"
}

# One server would take a quarter of an hour for all tests. So several share them, each in a copy of its own, and it only counts if together they ran every single one.
channels() {
    local name=$1 lane pids=() failed=0 passed
    for (( lane = 1; lane <= lanes; lane++ )); do
        ( cd "$copies/$name.$lane" && step "$name.$lane" 'All [0-9]+ required tests passed' \
            tools/gradle.sh -PgameTests -PtestChannels="${name#*-}" -Plane="$lane/$lanes" runGameTestServer && mods "$name.$lane" "build/gametest-${name#*-}" ) &
        pids+=($!)
    done
    for lane in "${pids[@]}"; do wait "$lane" || failed=1; done
    (( failed == 0 )) || return 1
    passed=$(grep -ohE 'All [0-9]+ required tests passed' "$run/$name".*.log | awk '{ sum += $2 } END { print sum }')
    [[ $passed == "$expected" ]] || { printf 'FAIL %s, %s tests passed, but there are %s\n' "$name" "$passed" "$expected"; return 1; }
    printf 'PASS %-15s All %s required tests passed in %s servers\n' "$name" "$passed" "$lanes"
}

part() {
    local name=$1 cpus=$2
    if [[ $name == package ]]; then
        step package 'BUILD SUCCESSFUL' tools/gradle.sh build
        return
    fi
    if [[ $name == channels-* ]]; then channels "$name"; return; fi
    cd "$copies/$name"
    case $name in
        server-minimal)
            step "$name" "All $minimal required tests passed" tools/gradle.sh -PgameTests -Pminimal runGameTestServer
            mods "$name" build/gametest-minimal ;;
        restart)
            step restart-Setup 'All 1 required tests passed' tools/gradle.sh -PgameTests -Ptrial="$trial" runRestartSetup
            mods restart-Setup "build/aw-restart/$trial"
            step restart-Verify 'All 1 required tests passed' tools/gradle.sh -PgameTests -Ptrial="$trial" runRestartVerify
            mods restart-Verify "build/aw-restart/$trial" ;;
        crash) step crash '^PASS: ' tools/crash-test.sh ;;
        cut | final) step "$name" '^PASS: ' tools/crash-test.sh "$name" ;;
        client-*)
            mkdir -p -m 700 build/client-smoke
            printf 'onboardAccessibility:false\nguiScale:2\nlang:%s\nrenderDistance:4\nsimulationDistance:5\npauseOnLostFocus:false\n' "${AW_LANG:-zh_cn}" > build/client-smoke/options.txt
            step "$name" AW_CLIENT_SMOKE_PASS xvfb-run -a -s '-screen 0 1280x800x24' tools/gradle.sh -PclientSmoke "-P${name#*-}" runClient
            mods "$name" build/client-smoke
            ! grep -E 'Failed to load model (appliedworkshops:|enderio:models/block/athena/)|Unable to load model: .appliedworkshops:' "$run/$name.log" ;;
    esac
}

# All of them test the same sources, even if those change while the first ones run.
for name in "${parts[@]}"; do
    case $name in
        package) ;;
        channels-*) for (( lane = 1; lane <= lanes; lane++ )); do copy "$name.$lane" || exit 1; done ;;
        *) copy "$name" || exit 1 ;;
    esac
done
pids=() index=0
for name in "${parts[@]}"; do
    cpus=
    case ${AW_CPUS:-} in
        '') ;;
        *[-,]*) cpus=$AW_CPUS ;;
        *) cpus=$(( AW_CPUS + index * 8 ))-$(( AW_CPUS + index * 8 + 7 )) ;;
    esac
    [[ -n ${AW_SERIAL:-} ]] || index=$((index+1))
    part "$name" "$cpus" &
    pids+=($!)
    [[ -z ${AW_SERIAL:-} ]] || wait $! || :
done
failed=0
for pid in "${pids[@]}"; do wait "$pid" || failed=1; done
(( failed == 0 )) || { printf 'FAILED\n'; exit 1; }
[[ " ${parts[*]} " == *' package '* ]] || { printf 'PASS: %s\n' "${parts[*]}"; exit 0; }
version=$(sed -n "s/^version = '\(.*\)'/\1/p" build.gradle)
python3 -I - "$run" "$version" <<'PY'
import json, zipfile, pathlib, re, sys
base = {'forge', 'ae2', 'guideme', 'appliedworkshops'}
extras = {'mekanism', 'appmek', 'appflux', 'glodium', 'industrialforegoing', 'titanium', 'ironfurnaces', 'enderio', 'expatternprovider', 'advanced_ae', 'geckolib',
          'mysticalagriculture', 'cucumber', 'productivebees', 'productivelib', 'hostilenetworks', 'placebo', 'actuallyadditions',
          'integrateddynamics', 'cyclopscore', 'commoncapabilities', 'architectury', 'refinedstorage', 'jade',
          'industrialforegoingsouls', 'immersiveengineering', 'occultism', 'curios', 'modonomicon', 'smartbrainlib', 'powah', 'ftblibrary', 'ftbteams', 'tiab'}
for log in pathlib.Path(sys.argv[1]).glob('*.log'):
    if log.stem in ('package', 'crash', 'cut', 'final'): continue
    mods = set(re.findall(r'^PackInfo named mod:(\w+)$', log.read_text(), re.M))
    assert base <= mods, (log, base - mods)
    if log.stem.endswith('minimal'):
        assert not mods & extras, (log, mods & extras)
    else:
        assert extras <= mods, (log, extras - mods)
        assert ('jei' in mods) == (log.stem == 'client-extras' or 'mm' in mods), log # That one cannot do without.
jar = pathlib.Path('build/libs/appliedworkshops-1.20.1-' + sys.argv[2] + '.jar')
with zipfile.ZipFile(jar) as z:
    names = set(z.namelist())
    assert z.testzip() is None
    assert {'META-INF/mods.toml', 'dev/appliedworkshops/AppliedWorkshops.class', 'logo.png',
            'data/appliedworkshops/dimension/rooms.json', 'data/appliedworkshops/recipes/core.json'} <= names
    assert 'version="' + sys.argv[2] + '"' in z.read('META-INF/mods.toml').decode()
    forbidden = [n for n in names if n.endswith(('.jar','.java','.log','.nbt')) or 'world_preset/' in n or
                 'Tests' in n or 'Smoke' in n or 'GuideShots' in n or 'Rig.class' in n or 'aw_restart' in n or
                 n.endswith('.class') and not n.startswith('dev/appliedworkshops/')]
    assert not forbidden, forbidden
    for name in names:
        if name.endswith('.json'): json.loads(z.read(name))
    langs = [json.loads(z.read('assets/appliedworkshops/lang/'+lang+'.json')) for lang in ('zh_cn','en_us')]
    assert langs[0].keys() == langs[1].keys()
    pages = {n for n in names if '/ae2guide/' in n and n.endswith('.md')}
    assert {n for n in pages if '/_zh_cn/' not in n} == {n.replace('/_zh_cn/', '/') for n in pages if '/_zh_cn/' in n}, pages
    assert json.loads(z.read('data/appliedworkshops/dimension/rooms.json')) == json.loads(pathlib.Path(
        'src/gametest/resources/data/minecraft/worldgen/world_preset/flat.json').read_text())['dimensions']['appliedworkshops:rooms']
print('PASS: distribution', jar, jar.stat().st_size, 'bytes')
PY

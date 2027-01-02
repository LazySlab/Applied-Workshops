#!/usr/bin/env bash
# Offline, read-only discovery of local tools and integration jars. No copying into a game instance.
set -euo pipefail
cd "$(dirname "$0")/.."
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.cache/gradle}"
if [[ -z ${GRADLE_BIN:-} ]]; then
    shopt -s nullglob
    cached=("$GRADLE_USER_HOME"/wrapper/dists/gradle-9.2.1-bin/*/gradle-9.2.1/bin/gradle)
    GRADLE_BIN=${cached[0]:-gradle}
fi
mods=${AW_MODS:-$PWD/local-mods}
extra=${AW_EXTRA_MODS:-$mods}
if ! compgen -G "$mods/appliedenergistics2-*.jar" > /dev/null; then
    printf '%s\n' 'Set AW_MODS to a directory containing AE2 and the compile-time dependencies (see README).' >&2
    exit 2
fi
# For the tests: mods that no pack here has. Without one of them, those that are about it do nothing.
more=${AW_MORE_MODS:-$HOME/.cache/aw-atm10/dev/mm/1.21.1}
[[ ! -d $more ]] || set -- "-PmoreModsDir=$more" "$@"
exec "$GRADLE_BIN" --offline --console=plain --max-workers=5 "-PmodsDir=$mods" "-PextraModsDir=$extra" ${AW_NEOFORGE:+"-PneoVersion=$AW_NEOFORGE"} "$@"

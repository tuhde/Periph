#!/usr/bin/env bash
# Usage: scripts/ci/changed.sh <job>
#
# Decides how much of CI job <job> a change needs, so a PR touching one chip
# does not rebuild all ~1,500 C++ apps. Called by scripts/ci/run.sh (so GitHub
# Actions and GitLab behave identically); prints eval-able assignments:
#
#   CI_RUN=1|0        run the job (1) or skip it (0)
#   CI_FILTER=...     C++ platform jobs: comma-separated app filter for
#                     cpp/scripts/build-all.sh / cpp/test_arduino_examples.sh;
#                     empty = build everything
#   CI_SHARDS=1       C++ platform jobs: the reduced app set is small enough
#                     for one runner; run.sh then runs shard 1 as 1/1 and
#                     skips the other shards. Empty = keep the CI matrix split
#   CI_REASON=...     one line for the log
#
# Scope:
#   PERIPH_CI_SCOPE=full   everything (workflow_dispatch / GitLab "web")
#   PERIPH_CI_BASE=<sha>   reduced scope: only what differs from this commit
#   neither set            everything (local runs, unknown base)
#   PERIPH_CI_HEAD=<rev>   compare against this instead of HEAD (testing)
# Anything unrecognised, and changes to shared code or CI itself, also run
# everything -- skipping is only done for paths we positively know.
set -euo pipefail

JOB="${1:?usage: changed.sh <job>}"
cd "$(git rev-parse --show-toplevel)"

CPP_JOBS=(arduino-avr linux-gcc pico-sdk stm32cube esp-idf zephyr)
OTHER_JOBS=(arduino-checks python registry nodejs java rust go-linux go-tinygo)

emit() { # <run 0|1> <filter> <reason>
    printf 'CI_RUN=%s\nCI_FILTER=%q\nCI_SHARDS=%q\nCI_REASON=%q\n' "$1" "$2" "${4:-}" "$3"
    exit 0
}
everything() { emit 1 "" "full scope: $1"; }

[ "${PERIPH_CI_SCOPE:-auto}" = full ] && everything "requested"
base="${PERIPH_CI_BASE:-}"
[ -n "$base" ] || everything "no base commit given"
case "$base" in *[!0]*) ;; *) everything "new branch (all-zero base)" ;; esac
if ! git cat-file -e "$base^{commit}" 2>/dev/null; then
    git fetch --no-tags --depth=1 origin "$base" >&2 2>/dev/null || true
    git cat-file -e "$base^{commit}" 2>/dev/null || everything "base $base unavailable"
fi

declare -A need=()
declare -A chip_seen=()
chips=()
cpp_everything=0
add_chip() { # <category> <name>; the name is a case-insensitive substring
    local k="$1/$2"
    [[ "$k" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]*$ ]] || { cpp_everything=1; return; }
    [ -n "${chip_seen[$k]:-}" ] || { chip_seen[$k]=1; chips+=("$k"); }
}
# A chip source may be shared (a base class or helper header such as
# MipiDcsTft.h), so follow the #include chain within cpp/src/chips and add every
# chip on it that has apps. A file that leads to no app builds everything.
app_paths=""
add_chip_source() { # <path under cpp/src/chips>
    local -a queue=("$1")
    local -A seen=()
    local file rest cat name i found=0 inc
    [ -n "$app_paths" ] || app_paths="$(git ls-files 'cpp/examples/*' 'cpp/tests/*')"
    case "$1" in *.cpp) queue+=("${1%.cpp}.h") ;; esac
    for ((i = 0; i < ${#queue[@]}; i++)); do
        file="${queue[i]}"
        [ -z "${seen[$file]:-}" ] || continue
        seen[$file]=1
        rest="${file#cpp/src/chips/}"; cat="${rest%%/*}"; name="${rest##*/}"; name="${name%%.*}"
        if grep -qiF -- "/$cat/$name" <<<"$app_paths"; then
            found=1; add_chip "$cat" "$name"
        fi
        case "$file" in
            *.h)
                while IFS= read -r inc; do
                    [ -n "$inc" ] && queue+=("$inc")
                done < <(git grep -lE "#include[[:space:]]+\"([^\"]*/)?${file##*/}\"" -- cpp/src/chips || true) ;;
        esac
    done
    [ "$found" = 1 ] || cpp_everything=1
}
mark() { local j; for j in "$@"; do need[$j]=1; done; }
plat_jobs() { # <cpp platform dir name> -> jobs
    case "$1" in
        arduino)   echo arduino-avr ;;
        linux)     echo linux-gcc ;;
        picosdk)   echo pico-sdk ;;
        espidf)    echo esp-idf ;;
        zephyr)    echo zephyr ;;
        stm32cube) echo stm32cube ;;
        *)         echo "${CPP_JOBS[@]}" ;;
    esac
}

while IFS= read -r f; do
    [ -n "$f" ] || continue
    case "$f" in
        # --- CI itself and the tooling it runs ------------------------------
        scripts/ci/*|.github/workflows/ci.yml|.gitlab-ci.yml)
            everything "CI definition changed ($f)" ;;

        # --- language trees (each has a cheap whole-tree job) ---------------
        python/*) mark python ;;
        nodejs/*) mark nodejs ;;
        jvm/*)    mark java ;;
        rust/*)   mark rust ;;
        go/*)     mark go-linux go-tinygo ;;

        # --- I2C registry: generated tables in every language ----------------
        registry/*)
            mark "${OTHER_JOBS[@]}" "${CPP_JOBS[@]}"; add_chip discovery "" ;;

        # --- C++ ------------------------------------------------------------
        cpp/src/chips/*/*)
            mark arduino-checks "${CPP_JOBS[@]}"; add_chip_source "$f" ;;
        cpp/src/discovery/*)
            mark arduino-checks "${CPP_JOBS[@]}"; add_chip discovery "" ;;
        cpp/README.md|cpp/keywords.txt|cpp/src/Periph.h|cpp/library.properties)
            mark arduino-checks ;;
        cpp/examples/*/*/*/*)
            rest="${f#cpp/examples/}"; plat="${rest%%/*}"; rest="${rest#*/}"
            cat="${rest%%/*}"; rest="${rest#*/}"; name="${rest%%/*}"
            # shellcheck disable=SC2046
            mark $(plat_jobs "$plat"); add_chip "$cat" "$name" ;;
        cpp/tests/*/*/*)
            rest="${f#cpp/tests/}"; cat="${rest%%/*}"; rest="${rest#*/}"; dir="${rest%%/*}"
            case "$dir" in
                *_test_linux|*_test_unit) mark linux-gcc ;;
                *_test_picosdk)   mark pico-sdk ;;
                *_test_espidf)    mark esp-idf ;;
                *_test_zephyr)    mark zephyr ;;
                *_test_stm32cube) mark stm32cube ;;
                *_test)           ;;  # ESP32 hardware sketches; CI has no ESP32 core
                *)                mark "${CPP_JOBS[@]}" ;;
            esac
            add_chip "$cat" "${dir%%_test*}" ;;
        cpp/tests/*/*_smoke.h)  # per-chip header shared by that chip's tests
            rest="${f#cpp/tests/}"; name="${rest#*/}"; name="${name%_smoke.h}"
            mark "${CPP_JOBS[@]}"; add_chip "${rest%%/*}" "${name%_spi}" ;;
        cpp/tests/*/*)  # other shared file inside a test category dir
            rest="${f#cpp/tests/}"; mark "${CPP_JOBS[@]}"; add_chip "${rest%%/*}" "" ;;
        cpp/scripts/generate-*|cpp/scripts/generate_*)  # write checked-in files; no build runs them
            mark arduino-checks ;;
        cpp/src/connection/*|cpp/src/storage/*|cpp/CMakeLists.txt|cpp/zephyr/*|cpp/boards/*|cpp/scripts/*|cpp/test_arduino_examples.sh)
            mark arduino-checks "${CPP_JOBS[@]}"; cpp_everything=1 ;;
        cpp/*)  # manual hardware scripts, probes, configs: nothing to build
            mark arduino-checks ;;

        # --- known not to affect CI -----------------------------------------
        specs/*|datasheets/*|wiki|wiki/*|sigrok/*|conformance/*|chip_defaults|.github/*|*.md|LICENSE*|.gitignore|.gitmodules) ;;

        *) everything "unrecognised path $f" ;;
    esac
done < <(git diff --name-only --no-renames "$base" "${PERIPH_CI_HEAD:-HEAD}")

if printf '%s\n' "${CPP_JOBS[@]}" | grep -qx -- "$JOB"; then
    [ -n "${need[$JOB]:-}" ] || emit 0 "" "no C++ change relevant to $JOB"
    if [ "$cpp_everything" = 1 ]; then everything "shared C++ code changed"; fi
    while IFS= read -r line; do
        line="${line%%#*}"; line="${line//[[:space:]]/}"
        [ -n "$line" ] && add_chip "${line%%/*}" "${line#*/}"
    done < scripts/ci/smoke.txt
    [ "$cpp_everything" = 0 ] || everything "unusable chip name"
    filter="$(IFS=,; echo "${chips[*]}")"
    # Few chips (smoke set included): one shard builds them all faster than
    # spreading them over several runners that each pay setup cost.
    shards=""; [ "${#chips[@]}" -le "${CI_SINGLE_SHARD_MAX_CHIPS:-20}" ] && shards=1
    emit 1 "$filter" "reduced scope: $filter" "$shards"
fi

[ -n "${need[$JOB]:-}" ] || emit 0 "" "no change relevant to $JOB"
emit 1 "" "changed files affect $JOB"

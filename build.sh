#!/usr/bin/env bash
# Build one or more apps from apps/ inside the shared Docker/Podman image.
#
#   ./build.sh              build every app under apps/
#   ./build.sh hello-kotlin build a single app
#   ./build.sh a b c        build a selection
#
# Environment overrides:
#   BUILD_TASK=assembleRelease   gradle task(s) to run   (default: assembleDebug)
#   IMAGE=androidbase-builder    builder image tag
#   GRADLE_CACHE_VOLUME=...      named volume for the gradle cache
#   SKIP_IMAGE_BUILD=1           assume the image already exists (used by CI)
#   CONTAINER_ENGINE=docker      force an engine instead of autodetecting
#   VERSION_CODE / VERSION_NAME  override the git-derived app version
#   KEYSTORE_DIR=...             where release.keystore + keystore.properties
#                                live (default: ./keystore, committed so every
#                                clone and CI signs with the same key)
set -euo pipefail
cd "$(dirname "$0")"

IMAGE="${IMAGE:-androidbase-builder}"
GRADLE_CACHE_VOLUME="${GRADLE_CACHE_VOLUME:-androidbase-gradle-cache}"
BUILD_TASK="${BUILD_TASK:-assembleDebug}"

# Automated versioning: yy.mmdd.## — the build date, plus the build number
# within that day. A version therefore says when it was built, which is what
# you actually want to know when someone is running a side-loaded APK.
#
# The sequence comes from, in order: an explicit BUILD_NUMBER, the CI run
# number, or a local counter kept per day in .build-number (gitignored, since
# it is a property of this machine rather than of the source).
DAY="$(date +%y%m%d)"

if [ -n "${BUILD_NUMBER:-}" ]; then
    SEQ="$BUILD_NUMBER"
elif [ -n "${GITHUB_RUN_NUMBER:-}" ]; then
    SEQ="$GITHUB_RUN_NUMBER"
else
    STATE_FILE=".build-number"
    SEQ=1
    if [ -f "$STATE_FILE" ]; then
        read -r saved_day saved_seq < "$STATE_FILE" || true
        if [ "${saved_day:-}" = "$DAY" ]; then
            SEQ=$((saved_seq + 1))
        fi
    fi
    printf '%s %s\n' "$DAY" "$SEQ" > "$STATE_FILE"
fi

# Two digits keeps the sequence inside the versionCode packing below; a
# 100th build in one day rolls over rather than colliding with tomorrow.
SEQ=$((10#$SEQ % 100))

# versionCode must be an increasing integer, so the same date is packed as
# yymmdd##. That stays well inside Android's 2100000000 ceiling until 2100.
VERSION_CODE="${VERSION_CODE:-$((10#$DAY * 100 + SEQ))}"
VERSION_NAME="${VERSION_NAME:-$(printf '%s.%s.%02d' \
    "${DAY:0:2}" "${DAY:2:4}" "$SEQ")}"
echo "==> Version: name=$VERSION_NAME code=$VERSION_CODE"

# CI runners can have BOTH engines installed while only one holds the
# builder image, so CONTAINER_ENGINE overrides autodetection.
ENGINE="${CONTAINER_ENGINE:-}"
if [ -z "$ENGINE" ]; then
    if command -v podman >/dev/null 2>&1; then
        ENGINE=podman
    elif command -v docker >/dev/null 2>&1; then
        ENGINE=docker
    else
        echo "error: neither podman nor docker found on PATH" >&2
        exit 1
    fi
fi
case "$ENGINE" in
    # SELinux relabel flag for bind mounts (Fedora et al.)
    podman) ZFLAG=":Z" ;;
    *)      ZFLAG="" ;;
esac

# Select apps: arguments, or every directory under apps/.
if [ "$#" -gt 0 ]; then
    APPS=("$@")
else
    APPS=()
    for dir in apps/*/; do
        APPS+=("$(basename "$dir")")
    done
fi

if [ "${SKIP_IMAGE_BUILD:-0}" != "1" ]; then
    echo "==> Building builder image: $IMAGE"
    "$ENGINE" build -t "$IMAGE" docker
fi

# --- Signing ---------------------------------------------------------------
# One self-signed keystore shared by every app so debug and release builds
# always carry the same signature (reinstalls just work). Generated once via
# keytool inside the builder image and stored in $KEYSTORE_DIR.
KEYSTORE_DIR="${KEYSTORE_DIR:-$(pwd)/keystore}"
KEYSTORE_FILE="$KEYSTORE_DIR/release.keystore"
KEYSTORE_PROPS="$KEYSTORE_DIR/keystore.properties"

if [ ! -f "$KEYSTORE_FILE" ] || [ ! -f "$KEYSTORE_PROPS" ]; then
    echo "==> No keystore found; generating one in $KEYSTORE_DIR"
    mkdir -p "$KEYSTORE_DIR"
    # Finite read (a bare `tr </dev/urandom | head` dies of SIGPIPE under pipefail)
    pass="$(head -c 48 /dev/urandom | base64 | tr -d '/+=\n' | head -c 32)"
    printf 'storePassword=%s\nkeyPassword=%s\nkeyAlias=androidbase\n' \
        "$pass" "$pass" > "$KEYSTORE_PROPS"
    "$ENGINE" run --rm -v "$KEYSTORE_DIR:/ks$ZFLAG" "$IMAGE" \
        keytool -genkeypair -keystore /ks/release.keystore -alias androidbase \
        -keyalg RSA -keysize 4096 -validity 10950 \
        -storepass "$pass" -keypass "$pass" \
        -dname "CN=AndroidBase"
fi

storePassword="" keyPassword="" keyAlias=""
. "$KEYSTORE_PROPS"

for app in "${APPS[@]}"; do
    dir="apps/$app"
    if [ ! -d "$dir" ]; then
        echo "error: no such app: $dir" >&2
        exit 1
    fi

    echo "==> Building $app ($BUILD_TASK)"

    # The test corpus lives at the repo root as a git submodule, outside the
    # app directory that becomes /workspace. Mount it read-only when it has
    # been checked out; the tests that use it skip cleanly when it hasn't, so
    # a plain clone still builds and still passes.
    CORPUS_MOUNT=()
    if [ -d "$(pwd)/test-docs" ]; then
        # ZFLAG is ":Z"; combined with :ro the separator has to be a comma.
        CORPUS_MOUNT=(-v "$(pwd)/test-docs:/test-docs:ro${ZFLAG:+,Z}")
    fi

    # ORG_GRADLE_PROJECT_* env vars become Gradle project properties.
    "$ENGINE" run --rm \
        "${CORPUS_MOUNT[@]}" \
        -v "$(pwd)/$dir:/workspace$ZFLAG" \
        -v "$GRADLE_CACHE_VOLUME:/home/gradle/.gradle" \
        -v "$KEYSTORE_FILE:/keystore.jks$ZFLAG" \
        -e "ORG_GRADLE_PROJECT_appVersionCode=$VERSION_CODE" \
        -e "ORG_GRADLE_PROJECT_appVersionName=$VERSION_NAME" \
        -e "ORG_GRADLE_PROJECT_appKeystoreFile=/keystore.jks" \
        -e "ORG_GRADLE_PROJECT_appKeystorePassword=$storePassword" \
        -e "ORG_GRADLE_PROJECT_appKeyAlias=$keyAlias" \
        -e "ORG_GRADLE_PROJECT_appKeyPassword=$keyPassword" \
        -w /workspace \
        "$IMAGE" gradle --no-daemon $BUILD_TASK

    # Collect only the variants this task actually built. Sweeping up every
    # APK under build/outputs would also pick up one left by an earlier run of
    # a different task and stamp today's version on yesterday's binary.
    # Only packaging tasks yield an APK: matching on "debug" alone would treat
    # testDebugUnitTest as one and re-stamp a stale binary.
    VARIANTS=""
    case "$BUILD_TASK" in
        *ssemble* | *undle*)
            case "$BUILD_TASK" in
                *ssembleDebug* | *undleDebug*)     VARIANTS="$VARIANTS debug" ;;
            esac
            case "$BUILD_TASK" in
                *ssembleRelease* | *undleRelease*) VARIANTS="$VARIANTS release" ;;
            esac
            if [ -z "$VARIANTS" ]; then
                VARIANTS="debug release"
            fi
            ;;
    esac

    if [ -z "$VARIANTS" ]; then
        echo "==> $BUILD_TASK produces no APK; nothing to collect"
        continue
    fi

    mkdir -p "output/$app"
    found=0
    for variant in $VARIANTS; do
        while IFS= read -r apk; do
            found=1
            # app-debug.apk -> <app>-<version>-debug.apk
            cp -v "$apk" "output/$app/${app}-${VERSION_NAME}-$(basename "$apk" | sed 's/^app-//')"
        done < <(find "$dir" -path "*/build/outputs/apk/$variant/*" -name '*.apk')
    done
    if [ "$found" = "0" ]; then
        echo "error: no APK produced for $app" >&2
        exit 1
    fi
done

echo "==> Done. APKs in output/:"
find output -name '*.apk'

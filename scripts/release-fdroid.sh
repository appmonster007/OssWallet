#!/usr/bin/env bash
# Builds a release APK for one distribution flavor (fdroid or full).
#
# fdroid flavor (default): builds the release APK twice (public, with Buy Me
# a Coffee enabled; and personal, with it disabled), replaces the GitHub
# release asset with the public build, and keeps the personal build
# local-only.
#
# full flavor (--flavor full): the "full" dimension (GMS features on) is not
# distributed via F-Droid's GitHub release, so this only builds the personal,
# locally-signed APK (Buy Me a Coffee disabled) and copies it to local-builds
# — no public build, no GitHub upload.
#
# Usage: scripts/release-fdroid.sh [release-tag] [--public-only] [--flavor fdroid|full]
#   release-tag defaults to fdroid-v1.0 (the recipe expects fdroid-v<versionName>)
#   --public-only skips the personal build; the release is created if it does not exist yet
#     (fdroid flavor only; ignored/invalid with --flavor full, which never does a public build)
#   --flavor selects the product flavor to build; defaults to fdroid

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

RELEASE_TAG="fdroid-v1.0"
PUBLIC_ONLY=false
FLAVOR="fdroid"

for arg in "$@"; do
  case "$arg" in
    --public-only) PUBLIC_ONLY=true ;;
    --flavor=*) FLAVOR="${arg#--flavor=}" ;;
    --flavor) FLAVOR_NEXT=true ;;
    *)
      if [[ "${FLAVOR_NEXT:-}" == "true" ]]; then
        FLAVOR="$arg"
        FLAVOR_NEXT=false
      elif [[ "$arg" != --* ]]; then
        RELEASE_TAG="$arg"
      fi
      ;;
  esac
done

case "$FLAVOR" in
  fdroid|full) ;;
  *) echo "error: --flavor must be 'fdroid' or 'full' (got '$FLAVOR')" >&2; exit 1 ;;
esac

if [[ "$FLAVOR" == "full" && "$PUBLIC_ONLY" == "true" ]]; then
  echo "error: --public-only has no effect with --flavor full (it never does a public/GitHub build)" >&2
  exit 1
fi

LOCAL_PROPS="local.properties"
APK_PATH="app/build/outputs/apk/${FLAVOR}/release/app-${FLAVOR}-release.apk"
GITHUB_ASSET_NAME="OssWallet-${FLAVOR}-release.apk"
LOCAL_BUILD_DIR="local-builds"
LOCAL_BUILD_NAME="OssWallet-${FLAVOR}-release-personal.apk"
EXPECTED_CERT_SHA256="e968d215e22eafbae0493192ccac59d3e5e2131550a4280021ea7bdb49ac92f4"

if [[ ! -f "$LOCAL_PROPS" ]]; then
  echo "error: $LOCAL_PROPS not found (expected release signing config + sdk.dir)" >&2
  exit 1
fi

ORIGINAL_FLAG_LINE="$(grep -E '^ENABLE_BUY_ME_A_COFFEE=' "$LOCAL_PROPS" || true)"

set_coffee_flag() {
  local value="$1"
  if grep -qE '^ENABLE_BUY_ME_A_COFFEE=' "$LOCAL_PROPS"; then
    sed -i '' -E "s/^ENABLE_BUY_ME_A_COFFEE=.*/ENABLE_BUY_ME_A_COFFEE=${value}/" "$LOCAL_PROPS"
  else
    printf '\nENABLE_BUY_ME_A_COFFEE=%s\n' "$value" >> "$LOCAL_PROPS"
  fi
}

restore_flag() {
  if [[ -n "$ORIGINAL_FLAG_LINE" ]]; then
    sed -i '' -E "s/^ENABLE_BUY_ME_A_COFFEE=.*/${ORIGINAL_FLAG_LINE}/" "$LOCAL_PROPS"
  else
    sed -i '' -E '/^ENABLE_BUY_ME_A_COFFEE=/d' "$LOCAL_PROPS"
  fi
}
trap restore_flag EXIT

apksigner_path() {
  local sdk_dir
  sdk_dir="$(grep -E '^sdk.dir=' "$LOCAL_PROPS" | cut -d= -f2-)"
  local build_tools_dir
  build_tools_dir="$(ls "$sdk_dir/build-tools" | sort -V | tail -1)"
  echo "$sdk_dir/build-tools/$build_tools_dir/apksigner"
}

verify_signature() {
  local apk="$1"
  local signer="$2"
  local digest
  digest="$("$signer" verify --print-certs "$apk" | grep 'SHA-256 digest' | head -1 | awk '{print $NF}')"
  if [[ "$digest" != "$EXPECTED_CERT_SHA256" ]]; then
    echo "error: $apk signed with unexpected cert ($digest), expected $EXPECTED_CERT_SHA256" >&2
    exit 1
  fi
  echo "signature OK: $apk ($digest)"
}

build_release() {
  local flavor_cap
  flavor_cap="$(tr '[:lower:]' '[:upper:]' <<< "${FLAVOR:0:1}")${FLAVOR:1}"
  ./gradlew "assemble${flavor_cap}Release" --console=plain
}

SIGNER="$(apksigner_path)"

if [[ "$FLAVOR" == "full" ]]; then
  echo "== Building personal full release (Buy Me a Coffee disabled, local only) =="
  set_coffee_flag false
  build_release
  verify_signature "$APK_PATH" "$SIGNER"
  mkdir -p "$LOCAL_BUILD_DIR"
  cp "$APK_PATH" "$LOCAL_BUILD_DIR/$LOCAL_BUILD_NAME"
  echo "personal build kept at $LOCAL_BUILD_DIR/$LOCAL_BUILD_NAME (never published)"
  echo "== Done =="
  exit 0
fi

echo "== Building public fdroid release (Buy Me a Coffee enabled) =="
set_coffee_flag true
build_release
verify_signature "$APK_PATH" "$SIGNER"

TMP_APK="$(mktemp -t "${GITHUB_ASSET_NAME}").apk"
cp "$APK_PATH" "$TMP_APK"

echo "== Uploading to GitHub release '$RELEASE_TAG' as $GITHUB_ASSET_NAME =="
mv "$TMP_APK" "$(dirname "$TMP_APK")/$GITHUB_ASSET_NAME"
if ! gh release view "$RELEASE_TAG" >/dev/null 2>&1; then
  gh release create "$RELEASE_TAG" --target "$(git rev-parse HEAD)" \
    --title "OssWallet ${RELEASE_TAG#fdroid-v} (F-Droid flavor, release-signed)" --notes "F-Droid flavor, release-signed."
fi
gh release upload "$RELEASE_TAG" "$(dirname "$TMP_APK")/$GITHUB_ASSET_NAME" --clobber
rm -f "$(dirname "$TMP_APK")/$GITHUB_ASSET_NAME"
gh release view "$RELEASE_TAG" --json assets -q '.assets[] | "\(.name) \(.size) \(.createdAt)"'

if $PUBLIC_ONLY; then echo "== Done (public only) =="; exit 0; fi

echo "== Building personal fdroid release (Buy Me a Coffee disabled, local only) =="
set_coffee_flag false
build_release
verify_signature "$APK_PATH" "$SIGNER"
mkdir -p "$LOCAL_BUILD_DIR"
cp "$APK_PATH" "$LOCAL_BUILD_DIR/$LOCAL_BUILD_NAME"
echo "personal build kept at $LOCAL_BUILD_DIR/$LOCAL_BUILD_NAME (never published)"

echo "== Done =="

#!/usr/bin/env bash
set -euo pipefail

repo_dir="${WALLHUB_STEAM_CONTENT_SDK_REPO:?Set WALLHUB_STEAM_CONTENT_SDK_REPO to the pinned SDK checkout}"
root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
readarray -t sdk_lock_values < <(python - "$root_dir/config/steam-content-sdk.lock.json" <<'PY' | tr -d '\r'
import json
import sys

with open(sys.argv[1], encoding="utf-8") as lock_file:
    lock = json.load(lock_file)
coordinate = lock["coordinate"]
parts = coordinate.split(":")
if len(parts) != 3 or parts[0] != "io.steamcontent.sdk" or parts[1] != "sc-content-android-preview":
    raise SystemExit(f"Unexpected SDK coordinate: {coordinate}")
print(lock["sdkSource"]["commit"])
print(parts[2])
PY
)
expected_commit="${sdk_lock_values[0]}"
aar_version="${sdk_lock_values[1]}"
actual_commit="$(git -C "$repo_dir" rev-parse HEAD)"
[[ "$actual_commit" == "$expected_commit" ]] || {
  echo "ERROR: SDK checkout is $actual_commit, expected $expected_commit" >&2
  exit 1
}

(
  cd "$repo_dir"
  SC_ANDROID_AAR_VERSION="$aar_version" SC_AAR_GRADLE_OFFLINE="${SC_AAR_GRADLE_OFFLINE:-0}" \
    ./scripts/check-android-aar.sh
)

source_version_dir="$repo_dir/target/build/android-aar/maven/io/steamcontent/sdk/sc-content-android-preview/$aar_version"
[[ -f "$source_version_dir/sc-content-android-preview-$aar_version.aar" ]] || {
  echo "ERROR: staged SDK AAR for locked version $aar_version was not produced" >&2
  exit 1
}
[[ -f "$source_version_dir/sc-content-android-preview-$aar_version.pom" ]] || {
  echo "ERROR: staged SDK POM for locked version $aar_version was not produced" >&2
  exit 1
}

# A clean checkout has no sc-sdk-maven directory at all: the staging tree is gitignored, and the lock is the
# only tracked thing that points at it. Create the parent before asking mktemp for a template inside it.
mkdir -p "$root_dir/sc-sdk-maven"
staging_root="$(mktemp -d "$root_dir/sc-sdk-maven/.repository.XXXXXX")"
cleanup_staging() {
  rm -rf "$staging_root"
}
trap cleanup_staging EXIT

target_version_dir="$staging_root/repository/io/steamcontent/sdk/sc-content-android-preview/$aar_version"
mkdir -p "$target_version_dir"
cp "$source_version_dir/sc-content-android-preview-$aar_version.aar" "$target_version_dir/"
cp "$source_version_dir/sc-content-android-preview-$aar_version.pom" "$target_version_dir/"

staged_repository="$root_dir/sc-sdk-maven/repository"
previous_repository="$root_dir/sc-sdk-maven/.repository.previous"
python "${root_dir}/scripts/sdk-artifact-lock.py" verify \
  --require-complete \
  --sdk-repo "$repo_dir" \
  --repository "$staging_root/repository"

rm -rf "$previous_repository"
if [[ -d "$staged_repository" ]]; then
  mv "$staged_repository" "$previous_repository"
fi
if mv "$staging_root/repository" "$staged_repository"; then
  rm -rf "$previous_repository"
else
  if [[ -d "$previous_repository" ]]; then
    mv "$previous_repository" "$staged_repository"
  fi
  exit 1
fi

"$root_dir/scripts/build-etc2.sh"

#!/usr/bin/env bash
# Prints REX_VERSION_NAME=<version> for CI's environment, from the versionName in androidApp/build.gradle.kts
# (where F-Droid reads it). On a release ($REX_RELEASE, such as v0.4.2) the tag must name that version, so
# a release can't go out with a number its APK doesn't carry. Other builds are <version>-dev.<run>.
set -euo pipefail
run="${1:?CI run number}"
version=$(sed -n 's/^ *versionName = "\(.*\)"$/\1/p' androidApp/build.gradle.kts)
code=$(sed -n 's/^ *versionCode = \([0-9]*\)$/\1/p' androidApp/build.gradle.kts)
if [[ -z "$version" || -z "$code" ]]; then
  echo "::error::No versionName or versionCode in androidApp/build.gradle.kts" >&2; exit 1
fi
IFS=. read -r major minor patch <<< "$version"
if [[ "$code" != "$((major * 10000 + minor * 100 + patch))" ]]; then
  echo "::error::versionCode $code doesn't match versionName $version (0.4.2 is 402, 1.2.3 is 10203)" >&2; exit 1
fi
if [[ -n "${REX_RELEASE:-}" ]]; then
  if [[ "$REX_RELEASE" != "v$version" ]]; then
    echo "::error::The release is $REX_RELEASE but androidApp/build.gradle.kts says $version. Raise the version there first, or release v$version." >&2
    exit 1
  fi
  echo "REX_VERSION_NAME=$version"
else
  echo "REX_VERSION_NAME=$version-dev.$run"
fi

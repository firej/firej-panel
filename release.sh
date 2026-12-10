#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

if [[ $# != 1 || ! -s "$1" ]]; then
    echo "Usage: ./release.sh <release-notes-file>" >&2
    exit 2
fi
notes=$1
version=$(python3 -c 'import xml.etree.ElementTree as ET; print(ET.parse("AndroidManifest.xml").getroot().attrib["{http://schemas.android.com/apk/res/android}versionName"])')
tag="v$version"
git check-ref-format "refs/tags/$tag"
if [[ -n "$(git status --porcelain)" ]]; then
    echo "Commit the release sources before publishing." >&2
    exit 1
fi
if git show-ref --verify --quiet "refs/tags/$tag"; then
    echo "$tag already exists locally. If its push failed, retry with git push origin refs/tags/$tag." >&2
    exit 1
fi
if [[ ! -f build/dev-key.p12 ]]; then
    echo "Restore the existing firej-panel signing key to build/dev-key.p12." >&2
    exit 1
fi

./build.sh
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
source_commit=$(git rev-parse HEAD)
# Package only the signed APK alongside the committed sources, in the tag only.
export GIT_INDEX_FILE="$work/index"
git read-tree "$source_commit"
blob=$(git hash-object -w build/firej-panel.apk)
git update-index --add --cacheinfo "100644,$blob,release/firej-panel.apk"
tree=$(git write-tree)
release_commit=$(git commit-tree "$tree" -p "$source_commit" -m "Package firej-panel $version")
unset GIT_INDEX_FILE
git tag -a "$tag" "$release_commit" -F "$notes"
git push origin "refs/tags/$tag"

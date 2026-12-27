#!/bin/bash
# Publishes a version of Oriel Test. All of them share one release, called "test" and marked as not finished.
# Oriel itself asks only for the newest finished release, so it never sees them.
#
#   NUMBER=12 bash release/test.sh <app-trial.apk>
#
# It needs GH_TOKEN, GITHUB_SHA and GITHUB_REPOSITORY, which GitHub sets, and every branch and tag of the project.
set -euo pipefail
work=$(mktemp -d)
mkdir "$work/out" "$work/earlier"
cp "$1" "$work/out/Oriel-Test-$NUMBER.apk"
names() { gh release view test --json assets --jq '.assets[].name' | tr -d '\r'; }

# What is new since the last test version. The first time, or when a version is made once more, what Oriel does not have yet.
if last=$(git rev-parse --quiet --verify 'refs/tags/test^{commit}') && [ "$last" != "$(git rev-parse HEAD)" ]; then range=("$last..HEAD"); else range=(--cherry-pick --right-only origin/main...HEAD); fi
# Only what changed in the app: whoever reads this does not see the tests.
git log --no-merges --format=%s "${range[@]}" -- $(cat release/app-files) > "$work/all.txt"
head -5 "$work/all.txt" > "$work/notes.txt"

cat > "$work/about.md" <<TEXT
For trying a version before Oriel itself gets it. Oriel Test is a separate app next to Oriel, with its own tabs and videos.

Tap \`Oriel-Test-$NUMBER.apk\` on the phone to install it. After that it finds new test versions by itself.

New in this one:
$(sed 's/^/- /' "$work/notes.txt")
TEXT
gh release view test > /dev/null 2>&1 || gh release create test --prerelease --latest=false --target "$GITHUB_SHA" --title "Oriel Test" --notes-file "$work/about.md"

# Phones on one of the last three test versions get only what changed.
known=()
for number in $(names | sed -nE 's/^(Oriel|Visor)-Test-([0-9]+)\.apk$/\2/p' | awk -v now="$NUMBER" '$1 < now' | sort -rn | sed -n 1,3p); do
  gh release download test --pattern "Oriel-Test-$number.apk" --pattern "Visor-Test-$number.apk" --dir "$work/earlier" && known+=("$number=$(ls "$work"/earlier/*-Test-"$number".apk)")
done
node release/pack.mjs "$work/out/Oriel-Test-$NUMBER.apk" "$NUMBER" "Test $NUMBER" "$work/out" "$work/notes.txt" "${known[@]}"

# The list goes last, so that it never names a file that is not there yet.
gh release upload test "$work"/out/*.apk "$work"/out/*.update --clobber
gh release upload test "$work/out/version.json" --clobber
gh api --silent --method PATCH "repos/$GITHUB_REPOSITORY/git/refs/tags/test" -f sha="$GITHUB_SHA" -F force=true
gh release edit test --prerelease --notes-file "$work/about.md"

# Three versions stay. A phone may be in the middle of getting the one before.
kept=" $(names | sed -nE 's/^(Oriel|Visor)-Test-([0-9]+)\.apk$/\2/p' | sort -rn | sed -n 1,3p | tr '\n' ' ')"
for name in $(names); do
  number=$(sed -nE 's/^([Oo]riel|[Vv]isor)-[Tt]est-([0-9]+)[.-].*/\2/p' <<< "$name")
  [ -z "$number" ] || [[ "$kept" == *" $number "* ]] || gh release delete-asset test "$name" --yes
done

#!/usr/bin/env bash

# file utilized in github actions to automatically update upstream

(
set -e
PS1="$"

current=$(sed -n 's/^purpurCommit = //p' gradle.properties)
mc_version=$(sed -n 's/^mcVersion = //p' gradle.properties)
upstream_ref=$(git ls-remote --exit-code https://github.com/PurpurMC/Purpur "refs/heads/ver/$mc_version")
upstream=${upstream_ref%%$'\t'*}

if [ "$current" != "$upstream" ]; then
    sed -i 's/purpurCommit = .*/purpurCommit = '"$upstream"'/' gradle.properties
    {
      ./gradlew applyAllPatches --stacktrace
      ./gradlew rebuildPaperApiFeaturePatches --stacktrace
      ./gradlew rebuildAllServerFeaturePatches --stacktrace
    } || exit

    git add .
    ./scripts/upstreamCommit.sh "$current"
fi

) || exit 1

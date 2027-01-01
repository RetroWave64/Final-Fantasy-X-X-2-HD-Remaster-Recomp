#!/bin/sh
# Run the search of the folder the player chose (GameFolder.java) on made-up folders, on the PC.
# Games.java needs Android, so its list of games is taken out of it into a small stand-in.
set -eu
export MSYS_NO_PATHCONV=1
HERE=$(cd "$(dirname "$0")/.." && (pwd -W 2>/dev/null || pwd))
DEV_TOOLS=${DEV_TOOLS:-$(cd ~ && (pwd -W 2>/dev/null || pwd))/dev-tools}
JDK=${JAVA_HOME:-$(ls -d "$DEV_TOOLS"/jdk-17* | head -1)}
T="$HERE/build/app_folder_test"; P=com/ffxthor/game
rm -rf "$T"; mkdir -p "$T/classes"
trap 'rm -rf "$T"' EXIT
{ echo 'package com.ffxthor.game; final class Games { static final class Game { final String title, exe, lib, data, magic;'
  echo 'Game(String t, String e, String l, String d, String m) { title = t; exe = e; lib = l; data = d; magic = m; } }'
  grep -E 'static final Game(\[\])? (FFX|FFX2|ALL) = ' "$HERE/android/app/src/main/java/$P/Games.java"; echo '}'; } > "$T/Games.java"
"$JDK/bin/javac" -d "$T/classes" "$T/Games.java" "$HERE/android/app/src/main/java/$P/GameFolder.java" "$HERE/android/app/src/test/java/$P/GameFolderTest.java"
"$JDK/bin/java" -cp "$T/classes" com.ffxthor.game.GameFolderTest

#!/usr/bin/env bash
# Runs a command that uses Gradle once a slot is free, so that builds in several worktrees don't exhaust memory.
#   scripts/gradle-slot.sh ./gradlew :app:assembleFossDebug
# GRADLE_SLOTS (default 2) builds run at once on this machine; every slot after the first also needs 10 GB available.
set -u
[ $# -gt 0 ] || { echo "usage: gradle-slot.sh <command...>" >&2; exit 2; }
dir="${XDG_CACHE_HOME:-$HOME/.cache}/switchboard/gradle-slots"
mkdir -p "$dir" || exit 2
available_kb() { awk '/^MemAvailable/ {print $2}' /proc/meminfo 2>/dev/null || echo 0; }
# Without flock (stock macOS) nothing can be queued.
command -v flock >/dev/null || exec "$@"
told=
while :; do
  for ((i = 1; i <= ${GRADLE_SLOTS:-2}; i++)); do
    [ "$i" -eq 1 ] || [ "$(available_kb)" -ge 10485760 ] || continue
    exec 9>"$dir/$i"
    if flock -n 9; then
      # Without 9>&- the Gradle daemon inherits the lock and holds the slot after the build.
      "$@" 9>&-
      exit
    fi
  done
  [ -n "$told" ] || { echo "gradle-slot: waiting for a free slot" >&2; told=1; }
  sleep 3
done

#!/usr/bin/env bash
set -euo pipefail

free -h
df -h .
ram_mb=$(awk '/^MemTotal:/ {print int($2 / 1024)}' /proc/meminfo)
cores=$(nproc)
workers=1
heap=1024
go_mem=384
if (( ram_mb >= 12000 )); then
  workers=$(( cores < 4 ? cores : 4 ))
  heap=4096
  go_mem=2048
elif (( ram_mb >= 7000 )); then
  # Leave room for the 2g app unit-test JVM (app/build.gradle) and native
  # overhead on ~8 GiB runners without swap; a 4096m Gradle heap left little
  # headroom when the daemon disappeared during :app:testOssDebugUnitTest.
  workers=$(( cores < 4 ? cores : 4 ))
  heap=2560
  go_mem=2048
elif (( ram_mb >= 3500 )); then
  workers=$(( cores < 2 ? cores : 2 ))
  heap=2048
  go_mem=1024
elif (( ram_mb < 1500 )); then
  heap=512
elif (( ram_mb < 3000 )); then
  heap=768
fi

# Keep the Kotlin compiler within the Gradle heap. Go's limit is per process.
{
  echo "GOMAXPROCS=$workers"
  echo "GOMEMLIMIT=${go_mem}MiB"
  echo "GOFLAGS=-p=$workers"
  echo "BUILD_ARGS=--max-workers=$workers --build-cache -Dorg.gradle.jvmargs=-Xmx${heap}m -Pkotlin.compiler.execution.strategy=in-process"
} >> "$GITHUB_ENV"
echo "Detected $cores CPUs and $ram_mb MiB RAM. Using $workers workers and a $heap MiB Gradle heap." >> "$GITHUB_STEP_SUMMARY"

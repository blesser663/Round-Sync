#!/usr/bin/env bash
set -euo pipefail

free -h
df -h .
# Leave room for the OS, runner and Android build tools. Heap is not total RSS.
ram_mb=$(awk '/^MemTotal:/ {print int($2 / 1024)}' /proc/meminfo)
heap=1024
if (( ram_mb < 3000 )); then heap=768; fi
if (( ram_mb < 1500 )); then heap=512; fi
{
  echo 'GOMAXPROCS=1'
  echo 'GOMEMLIMIT=384MiB'
  echo 'GOFLAGS=-p=1'
  echo "BUILD_ARGS=--max-workers=1 --no-parallel --build-cache -Dorg.gradle.jvmargs=-Xmx${heap}m -Pkotlin.compiler.execution.strategy=in-process"
  echo 'JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=1 -XX:+UseSerialGC'
} >> "$GITHUB_ENV"
echo "Runner has ${ram_mb} MiB RAM. Gradle heap limit is ${heap} MiB." >> "$GITHUB_STEP_SUMMARY"

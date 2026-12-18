#!/usr/bin/env bash

# The flows overwrite shared storage and change global settings. Gradle connected
# tests may target every online device, so require a single Android emulator.
require_test_emulator() {
    local listing serial state target="" qemu abis
    listing=$(adb devices) || return 1
    while read -r serial state _; do
        [[ "$state" == device ]] || continue
        if [[ -n "$target" ]]; then
            echo "Disconnect other devices before running on a disposable emulator." >&2
            return 1
        fi
        target=$serial
    done <<< "$listing"
    if [[ ! "$target" =~ ^emulator-[0-9]+$ ]]; then
        echo "Expected one online disposable x86_64 emulator (found: ${target:-none})." >&2
        return 1
    fi
    if [[ -n "${ANDROID_SERIAL:-}" && "$target" != "$ANDROID_SERIAL" ]]; then
        echo "Expected ANDROID_SERIAL=$ANDROID_SERIAL, found $target." >&2
        return 1
    fi
    qemu=$(adb -s "$target" shell getprop ro.kernel.qemu) || return 1
    abis=$(adb -s "$target" shell getprop ro.product.cpu.abilist) || return 1
    if [[ "${qemu%$'\r'}" != 1 || ",${abis%$'\r'}," != *,x86_64,* ]]; then
        echo "Refusing to run on $target without emulator and x86_64 support." >&2
        return 1
    fi
    export ANDROID_SERIAL="$target"
}

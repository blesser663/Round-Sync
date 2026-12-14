#!/usr/bin/env bash
# Source only in the dependency scan step. Nothing is installed on the host.
set -euo pipefail
if command -v php >/dev/null && php -r 'exit(extension_loaded("simplexml") && extension_loaded("zip") && extension_loaded("mbstring") ? 0 : 1);'; then
    return
fi

scan_dir=$(mktemp -d "$RUNNER_TEMP/scan-php.XXXXXXXX")
trap 'rm -rf -- "$scan_dir"' EXIT
(
    cd "$scan_dir"
    mkdir -p lists/partial root
    opts=(-o "Dir::State::lists=$scan_dir/lists" -o Dir::Cache::pkgcache= -o Dir::Cache::srcpkgcache=)
    apt-get "${opts[@]}" -qq update
    php_cli=$(apt-cache "${opts[@]}" depends php-cli | awk '/Depends: php[0-9].*-cli/ {print $2; exit}')
    [[ $php_cli =~ ^php[0-9]+\.[0-9]+-cli$ ]]
    php_base=${php_cli%-cli}
    packages=("$php_cli" "$php_base-common" "$php_base-xml" "$php_base-zip" "$php_base-mbstring" "$php_base-curl")
    apt-get "${opts[@]}" --simulate --no-install-recommends install "${packages[@]}" > plan
    awk '/^Inst lib/ && $3 !~ /^\[/ {print $2}' plan > libraries
    mapfile -t libs < libraries
    apt-get "${opts[@]}" download "${packages[@]}" "${libs[@]}"
    for package in *.deb; do dpkg-deb -x "$package" root; done
    ln -s "$php_base" root/usr/bin/php
    mkdir ini
    for extension in ctype fileinfo iconv mbstring dom simplexml xml xmlreader xmlwriter zip curl; do
        echo "extension=$extension" >> ini/scan.ini
    done
    echo "extension_dir=$(dirname "$(find "$scan_dir/root/usr/lib/php" -name simplexml.so -print -quit)")" > php.ini
)
export PATH="$scan_dir/root/usr/bin:$PATH"
export LD_LIBRARY_PATH="$scan_dir/root/usr/lib/$(uname -m)-linux-gnu${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
export PHP_INI_SCAN_DIR="$scan_dir/ini"
export PHPRC="$scan_dir/php.ini"
php -r 'foreach (["simplexml", "zip", "mbstring"] as $ext) if (!extension_loaded($ext)) exit(1);'

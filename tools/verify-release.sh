#!/usr/bin/env bash
# Public certificate of DP_Tasker v0.10.33. Never accept debug or unrelated signers.
set -euo pipefail
apk=${1:?APK required}
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}
tools="$sdk/build-tools/37.0.0"
expected=9c70b2d03c97c1b7425679a65a87ec9f35b4c9453402038867d153dddb5d0821
certs=$("$tools/apksigner" verify --print-certs "$apk")
actual=$(sed -n 's/^.*certificate SHA-256 digest: //p' <<<"$certs")
if [[ "$actual" != "$expected" ]]; then
    echo "Подпись APK отличается от релизной подписи DP_Tasker" >&2
    exit 1
fi
info=$("$tools/aapt" dump badging "$apk")
package=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<<"$info")
version=$(sed -n "s/^package: .*versionName='\([^']*\)'.*/\1/p" <<<"$info")
[[ -z "${2:-}" || "$package" == "$2" ]] || { echo "Неожиданный пакет $package" >&2; exit 1; }
[[ -z "${3:-}" || "$version" == "$3" ]] || { echo "Неожиданная версия $version" >&2; exit 1; }
code=$(sed -n "s/^package: .*versionCode='\([^']*\)'.*/\1/p" <<<"$info")
[[ -z "${4:-}" || "$code" == "$4" ]] || { echo "Неожиданный код версии $code" >&2; exit 1; }
echo "Подпись проверена · $package · $version · $actual"

#!/usr/bin/env bash
# Checks the permissions a built APK requests against
# .github/audit/allowed-permissions.txt: the shipped file itself, after every
# build step. Usage: check-apk-permissions.sh AAPT2 APK
set -euo pipefail
aapt2=$1
apk=$2
allowlist="$(dirname "$0")/allowed-permissions.txt"
mapfile -t allowed < <(sed -e 's/#.*//' -e 's/[[:space:]]//g' "$allowlist" | grep -v '^$')
mapfile -t requested < <("$aapt2" dump permissions "$apk" \
    | sed -n "s/^uses-permission[^:]*: name='\([^']*\)'.*/\1/p" | sort -u)

status=0
for name in "${requested[@]}"; do
    ok=0
    for entry in "${allowed[@]}"; do
        if [[ $entry == \** ]]; then
            [[ $name == *"${entry:1}" ]] && ok=1
        else
            [[ $name == "$entry" ]] && ok=1
        fi
    done
    if [ $ok -eq 0 ]; then
        case $name in
            *INTERNET*|*NETWORK_STATE*|*WIFI_STATE*|*NEARBY_WIFI_DEVICES*|*BLUETOOTH*|*AD_ID*|*ACCESS_ADSERVICES*)
                echo "::error::$(basename "$apk") requests $name: network access is never allowed, the app must stay offline" ;;
            *)
                echo "::error::$(basename "$apk") requests $name, which isn't in .github/audit/allowed-permissions.txt" ;;
        esac
        status=1
    fi
done
[ $status -eq 0 ] && echo "$(basename "$apk"): ${#requested[@]} permissions, all allowed: ${requested[*]}"
exit $status

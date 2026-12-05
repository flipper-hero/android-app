#!/usr/bin/env bash
set -euo pipefail

artifact=${1:?Pass the Play APK or app bundle}
unzip -tq "$artifact" >/dev/null
case "$artifact" in
    *.apk)
        dex_pattern='classes*.dex'
        res_entry='resources.arsc'
        ;;
    *.aab)
        dex_pattern='base/dex/*.dex'
        res_entry='base/resources.pb'
        ;;
    *) echo 'Expected an APK or AAB' >&2; exit 1 ;;
esac

unzip -Z1 "$artifact" | grep -E '\.dex$' >/dev/null
dex_text=$(unzip -p "$artifact" "$dex_pattern" | strings)
forbidden_dex='badusb_execute|rpc_raw|set_engagement_mode|generate_engagement_report|marauder_bridge\.fap|GpioBridge|FlipperGpioPin|proxmark5|Pm5Client|Pm5BleTransport|Pm5FlipperTransport|pm5_bridge'
if printf '%s\n' "$dex_text" | grep -E "$forbidden_dex"; then
    echo 'Full-edition symbols found in Play DEX:' >&2
    exit 1
fi

if unzip -Z1 "$artifact" | grep -qx "$res_entry"; then
    res_text=$(unzip -p "$artifact" "$res_entry" | strings)
    forbidden_res='badusb_execute|rpc_raw|set_engagement_mode|generate_engagement_report|marauder_bridge|Hold to arm|Engagement mode|Proxmark 5|Flipper Bridge'
    if printf '%s\n' "$res_text" | grep -E "$forbidden_res"; then
        echo 'Full-edition strings found in Play resources:' >&2
        exit 1
    fi
fi

echo 'Play artifact excludes full-edition tools and strings.'

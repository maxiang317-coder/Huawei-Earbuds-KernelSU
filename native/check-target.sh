#!/system/bin/sh

[ "$KSU" = true ] && [ "$BOOTMODE" = true ] || abort '! Install in KernelSU Manager.'
version="$(getprop ro.mi.os.version.incremental)"
[ -n "$version" ] || version="$(getprop ro.build.version.incremental)"
case "$version" in
    OS4.[0-9]*) ;;
    *) abort '! This module requires HyperOS 4.' ;;
esac
sdk="$(getprop ro.build.version.sdk)"
case "$sdk" in
    ''|*[!0-9]*) abort '! Could not determine Android API level.' ;;
esac
[ "$sdk" -ge 34 ] || abort '! This module requires Android 14 or later.'
case ",$(getprop ro.product.cpu.abilist64)," in
    *,arm64-v8a,*) ;;
    *) abort '! This module requires a 64-bit ARM Android system.' ;;
esac

has_system_package() {
    cmd package list packages -s --user 0 "$1" | grep -Fxq "package:$1"
}

has_system_package com.milink.service || ui_print '- MiLink is missing. Native device details are unavailable.'
has_system_package miui.systemui.plugin || ui_print '- The SystemUI plugin is missing. Device center thumbnails are unavailable.'
set_perm "$MODPATH/zygisk/arm64-v8a.so" 0 0 0644

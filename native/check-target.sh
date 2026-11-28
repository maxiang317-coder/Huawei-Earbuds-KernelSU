#!/system/bin/sh

[ "$KSU" = true ] && [ "$BOOTMODE" = true ] || abort '! Install in KernelSU Manager.'
[ "$(getprop ro.product.device)" = fuxi ] || abort '! This build is for Xiaomi 13 (fuxi).'
[ "$(getprop ro.mi.os.version.incremental)" = OS4.0.0.12.XMCCNXM ] || abort '! Unsupported HyperOS build.'
[ "$(getprop ro.build.version.sdk)" = 37 ] || abort '! Unsupported Android SDK.'

active_package_version() {
    cmd package list packages --show-versioncode "$1" | awk -v name="package:$1" '
        $1 == name { sub(/^versionCode:/, "", $2); print $2; exit }
    '
}

[ "$(active_package_version com.milink.service)" = 180020201 ] || abort '! Unsupported MiLink version.'
[ "$(active_package_version miui.systemui.plugin)" = 183022200 ] || abort '! Unsupported SystemUI plugin version.'
set_perm "$MODPATH/zygisk/arm64-v8a.so" 0 0 0644

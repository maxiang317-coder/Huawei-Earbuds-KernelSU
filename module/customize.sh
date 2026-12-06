#!/system/bin/sh

install_earbuds() {
  local apk="$MODPATH/Huawei-Earbuds.apk"
  local package='local.earbuds.ksu'
  local sdk user expected digest apk_size installed installed_version output

  [ "$KSU" = true ] && [ "$BOOTMODE" = true ] || abort '! Install this ZIP in KernelSU Manager.'
  sdk="$(getprop ro.build.version.sdk)"
  case "$sdk" in
    ''|*[!0-9]*) abort '! Could not determine Android API level.' ;;
  esac
  [ "$sdk" -ge 34 ] || abort '! Huawei Earbuds requires Android 14 or later.'
  user="$(am get-current-user)"
  case "$user" in
    ''|*[!0-9]*) abort '! Could not determine the active Android user.' ;;
  esac

  read -r expected < "$MODPATH/apk.sha256" || abort '! Missing APK checksum.'
  digest="$(sha256sum "$apk")" || abort '! Could not read APK.'
  [ "${digest%% *}" = "$expected" ] || abort '! APK checksum mismatch.'
  apk_size="$(stat -c %s "$apk")" || abort '! Could not determine APK size.'

  if ! installed="$(cmd package list packages --user "$user" --show-versioncode "$package" 2>&1)"; then
    ui_print "$installed"
    abort '! Android Package Manager query failed.'
  fi
  installed_version="$(printf '%s\n' "$installed" | awk -v name="package:$package" '$1 == name { sub(/^versionCode:/, "", $2); print $2; exit }')"
  case "$installed_version" in
    '' ) ;;
    *[!0-9]*) abort '! Invalid installed APK version.' ;;
    *)
      if [ "$installed_version" -ge 13 ]; then
        ui_print "- Keeping installed Huawei Earbuds (version code $installed_version)."
        return 0
      fi
      ;;
  esac

  if ! output="$(cmd package install -r --user "$user" -S "$apk_size" < "$apk" 2>&1)"; then
    ui_print "$output"
    abort '! Android Package Manager could not install Huawei Earbuds.'
  fi
  ui_print "$output"
}

install_earbuds
ui_print '- Open Huawei Earbuds from the launcher to grant Nearby Devices access.'

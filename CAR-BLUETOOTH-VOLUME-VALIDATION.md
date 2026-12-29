# Bluetooth Car volume option - 0.2.4

**Superseded by the November 6 live-call investigation:** enabling this option on
0.2.4 broke incoming call audio on the Pixel. The earlier checks below did not
exercise a real call with the option running. Keep it off on 0.2.4; see
[CALL-AUDIO-FIX-0.2.5.md](CALL-AUDIO-FIX-0.2.5.md) for the repair and current status.

Date: 2026-11-06. Main app: version 0.2.4, versionCode 6.

The global `max_media_volume_for_car_bluetooth` option defaults off. With root and
the monitor enabled, it uses Android's saved Audio device type: Car classification,
not a Bluetooth name, advertised device class, or one truck address. It operates
independently of Android Auto profiles and the Android Auto watchdog's idle exits.
No truck-specific volume preference was found in the APK-matched 0.2.3 source or
the installed app's current preference keys. Existing target/profile routing stays intact.

The worker requires a stable, single media output before a one-time increase.
It writes a separate private ownership journal before requesting maximum volume.
The root helper checks route, current volume, category, normal audio mode,
protected playback, a short-lived cancellation token, and expiry before changing
STREAM_MUSIC, then verifies the result. Unknown or uncertain state never authorizes
an increase; uncertain increases are not blindly retried. Stop, disable and settings
restore revoke pending commands. Calls and Assistant protection defer cleanup.

Restoration preserves Android's native per-device volume restoration and manual
adjustments. A known ordinary-output baseline is restored only if that same output
still has AAARP's owned maximum. Other headphones are left at their own level.
If monitoring starts while already in a car, the app cannot reconstruct a previously
unobserved speaker/headphone level. Stop on that car can restore its captured
pre-increase level. The feature requires Android 13+ and the primary Android user.

## Verification

- Checked-in wrapper: `assembleDebug testDebugUnitTest lintDebug --continue --console=plain`.
- All five modules built; 240 unit tests, zero failures/errors/skips.
- Lint: zero errors, 66 warnings across all modules.
- APK signature and alignment verified. Main and both volume helpers use the same
  debug certificate, SHA-256
  `5698d734ba882adcc3e19e3b059fb771de945dfd85fb8991b96b8bf095c5a3db`.
- Both preservation manifests verified before and after APK transfer: all 111 files.
- Physical Android 17 phone: the new root helper ran from the candidate APK without
  installing it. It read the selected speaker route, volume 12/25, readable saved
  categories and an active ringtone guard. A stale car-route increase and an
  expired-lease request were rejected; before/after media volume remained 12/25.
  The active protection also rejected the latter request before mutation, so this
  does not independently prove the on-device expiry branch. Ten lease unit tests
  cover expiry, replacement, deletion, invalid paths and malformed data.
- The phone check caught an app_process ContentProvider access failure. Category
  reads now use the verified, bounded `/system/bin/settings` subprocess instead.
- The temporary phone test APK was removed. Installed APK/settings/permissions,
  root grants, helper packages and LSPosed state were not changed.
- No installation, uninstall, commit or push performed.

The full physical Car connect -> maximum -> disconnect -> restoration cycle,
manual changes, car-to-earbud switching, calls, Assistant, reboot and screen-off
acceptance remain to be tested with the new installed app and a real Car output.
Unit tests and the read-only phone check do not prove those physical behaviors.

## Deliverable

`AAARP-0.2.4-debug.apk` (also `app/build/outputs/apk/debug/app-debug.apk`)

SHA-256:
`01DD6DE568889770F6ED4FC9400E54FC4D3296581E52A6B2A0890CDDBD18C396`

Build log and physical helper output are local ignored artifacts under
`.gradle/car-volume-validation/`. The installed phone app remains the verified
0.2.3/code 5 APK, SHA-256
`148E2705F7FF1BE12BC50B1A3328BDA1E31644F509CDF1041B88C664DC5D8375`.

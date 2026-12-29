# Call audio regression in 0.2.4

Date: 2026-11-06. Affected feature: **Max media volume for Bluetooth devices saved as Car**.

The Pixel 11 Pro Fold could transmit microphone audio but could not hear the
other phone. Earbuds and speakerphone were reported affected. The user reproduced
the failure with the monitor enabled and confirmed that disabling only the new
car-volume option restored calls. A fresh call also worked with AAARP installed
but force-stopped. Stopping AAARP after a call had already failed did not repair
that call; a new call was needed.

## Evidence

The installed main APK was verified as 0.2.4/code 6, SHA-256:
`01DD6DE568889770F6ED4FC9400E54FC4D3296581E52A6B2A0890CDDBD18C396`.

During the failed 12:06 call, Telecom owned call mode and the selected SCO route.
Call volume was unmuted at 7/15. AAARP reported no owned communication route,
active notification mute, or active loudness processing. Audio HAL logs initially
routed the call downlink to the headset, then changed it to `null-sink` at
12:06:10.430 while leaving the microphone uplink intact. A car-volume root-query
process exited at 12:06:10.354. In the working 12:10 call, the downlink stayed on
the headset until hang-up. Call recording was active in both captures.

Android 17's audio policy implementation attributes its internal telephony RX
source to UID 0. When the last native audio-policy notification client for a UID
dies, the service releases that UID's resources, including its audio sources.
The old short-lived root helper used AudioManager device enumeration, creating
a native UID 0 client, and then exited. That lifecycle can collide with the
platform's UID 0 call receive source. The observed timing, RX-only failure and
feature-only A/B result match this mechanism. The vendor audio binary was not
disassembled; this source-level mechanism is corroborating evidence.

Primary source references:

- [AudioPolicyService: notification-client death and releaseResourcesForUid](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android17-release/services/audiopolicy/service/AudioPolicyService.cpp)
- [AudioPolicyManager: connectTelephonyRxAudioSource and clearAudioSources](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android17-release/services/audiopolicy/managerdefault/AudioPolicyManager.cpp)
- [Public API 33 getAudioDevicesForAttributes](https://developer.android.com/reference/android/media/AudioManager#getAudioDevicesForAttributes(android.media.AudioAttributes))

## Repair scope

The repaired car-volume implementation must run audio device, mode, playback and
volume APIs in AAARP's ordinary application process. Root is needed only to read
the saved device category inventory through `settings`. No transient root
process may create an AudioManager/AudioSystem client. The old root entry point
rejects stale invocations before audio access.

Call and Assistant protection must defer polling and retain pending restoration.
The existing media-volume ownership journal, exact device matching, manual-volume
respect, one-time increase and conditional restoration remain in place. Existing
communication routing, Android Auto hook, volume helpers and profiles are outside
this repair.

## Settings and physical status

The user restored their own last-night backup. A full raw XML and data archive
were saved locally in two copies. A portable settings export contains all 90
exportable preferences; monitor state is deliberately excluded. A second safe
export records the working configuration with the car-volume option disabled.
Both portable files were copied to the phone's `Download/AAARP` directory and
their SHA-256 values were checked against the local copies.

Original diagnostics remain private, ignored outputs under
`.gradle/call-audio-20261106/`. No uninstall, commit or push was performed.

The user physically confirmed the 0.2.4 workaround. Candidate 0.2.5 validation and
any subsequent physical acceptance results are recorded separately below; a host
test or build does not establish heard audio or a real Car connection cycle.

## 0.2.5 validation

- Checked-in wrapper: `assembleDebug testDebugUnitTest lintDebug --continue --console=plain`.
- All five modules built. 248 tests passed (240 app, 6 hook, 2 common), with zero
  failures, errors or skips. The two helper APK modules have no separate tests.
- Lint: zero errors, 69 warnings. The new warnings are API annotation/style advice;
  no minimum API increase or lint suppression was added for the repair.
- Two regression tests execute the retired root entry point in a separate host JVM
  without Android stubs. Both old READ and SET invocations reject before audio
  initialization; the SET test also verifies its lease file is unchanged.
- Six new executable mutation-policy tests cover call protection, fixed volume,
  route/manual-volume/bounds changes, category loss, disabled increases and cleanup.
- Main APK signature and alignment verified. Its certificate matches the installed
  0.2.4 main APK. Version: 0.2.5/code 7.
- APK SHA-256: `C8D3A38BC439E674D5796E6D5F20854C8303D464AEA86FA27E5349BC86A5855B`.
- Installed the main APK in place over ADB. On-phone installed SHA-256 matches.
  No uninstall or helper/hook replacement. All 91 settings matched before/after.
- The candidate APK is also in the phone's `Download/AAARP` directory.
- Historical preservation manifests pass for all 111 files before and after transfer.

The user confirmed a live 0.2.5 call worked with **both monitoring and the car-volume
option enabled**. Continuous policy snapshots at 12:22:20, 12:22:25 and 12:22:31
retain both telephony audio sources, including the UID 0 receive source. They are
released normally after hang-up at 12:22:35. Diagnostic recording was then stopped.
The final settings leave both controls enabled, as used in the successful test.

A real Car connect -> maximum -> disconnect -> restoration cycle remains a separate
physical acceptance check. The public media-volume write can be restricted by
platform policy; the code verifies readback and does not blindly retry an uncertain
increase. The successful call does not establish that separate volume-cycle behavior.

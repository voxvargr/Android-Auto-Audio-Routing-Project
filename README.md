Alright so this may be a niche issue but I vibe coded a solution and looking for testers or if anyone wants to play with the code, whatever, free to use.

I did use AI to make this



AAARP is aimed at solving an issue for me. I use aftermarket wireless android auto headunits in multiple cars and now on my motorcycle (gets my phone off the handlebars and still lets me answer calls and listen to music) Anyways, the problem is android auto doesn't allow me to route audio as cleanly as I want to. In the cars it works okay, sometimes playing through the phone speaker instead of the bluetooth radio BUT the biggest issue is when using it on my motorcycle it defaults to routing everything through the phone speaker and if I switch to "bluetooth" it routes it to my watch not my earbuds. That's where this app comes in with root permissions it hooks into the system after android auto hijacks all audio and lets you switch outputs down to specific bluetooth devices.

Current watchdog behavior: pick a default Bluetooth audio target, start the monitor, and AAARP waits until Android Auto is running and that target is actually connected before it routes anything. If the target is not connected, AAARP leaves Android Auto alone, which is useful when another car/headunit already behaves correctly. For set-and-forget use, leave the monitor running with "Restore monitor after reboot" enabled and request the battery exemption.

With "Avoid call-quality Bluetooth during media playback" enabled, the monitor does not open
a Bluetooth SCO communication route during idle Android Auto or ordinary music playback.
Long pauses do not reopen that voice channel. This removes AAARP's idle SCO requests associated
with the Jensen head unit's phantom-call display and brief call-quality transition; physical
truck validation is still required.
The saved Bluetooth target remains selected; actual calls and Assistant sessions retain the
platform's communication routing. Passive hotword activity does not authorize a new SCO request.
AAARP releases only a SCO request it owns, and leaves active communication alone. Automatic audio changes yield whenever Android leaves normal audio
mode, including call screening and redirected calls. Device diagnostics prioritize current
communication/Bluetooth state and bound verbose sections so they survive large Pixel dumps.

Profiles: use "Detect AA" while connected to a wireless Android Auto unit, tune the settings for that unit, then tap "Save Profile". AAARP maps the current Wi-Fi Android Auto identity to that profile and uses it automatically the next time that same unit is detected. If no saved profile matches, the Default profile is used.

GPS warm-up: the optional "Warm up GPS when Android Auto starts" profile setting briefly asks Android's GPS provider for a fresh fix when Android Auto is first detected, then stops listening. This cannot force Google Maps to accept a location, but it can wake the phone's satellite location path before Maps times out. For phone-in-pocket startup, grant Precise Location and set Location to "Allow all the time" in Android's app permission screen.

## Bluetooth car media volume

The optional global **Max media volume for Bluetooth cars** setting uses **Audio device type:
Car** from Android's Bluetooth device settings. Enable **Use root for diagnostics and volume
controls** and keep the monitor running. When a Car device becomes the active media output,
AAARP raises media volume to maximum once, then restores the previous level when leaving that
car connection. It restores only a level AAARP still owns: Android's per-device restoration and
manual adjustments are preserved. If monitoring starts while already in a car, AAARP cannot
reconstruct an unobserved previous speaker/headphone level. The setting defaults
off and applies across all Android Auto profiles, including ordinary Bluetooth use without
Android Auto. Unreadable or uncertain device categories do not authorize a volume increase.
This connection setting is separate from the loudness leveler and does not change call volume.
It requires root and Android 13 or newer, and currently supports the primary Android user.
The previous level is journaled before any increase. Unknown routes, calls and Assistant
sessions defer changes; Stop/disable cancels pending increases and restores an owned change.

Version 0.2.4's car-volume helper can break incoming call audio on the tested Android 17
Pixel. Keep this option off on 0.2.4. The 0.2.5 repair runs audio queries and volume
changes in the normal AAARP process; root only reads the saved Bluetooth categories.
See [CALL-AUDIO-FIX-0.2.5.md](CALL-AUDIO-FIX-0.2.5.md) for the live-call evidence and
validation status.

## Diagnostics history

While the monitor is running, AAARP maintains its own rolling 48-hour history in private app
storage. Bluetooth connections/disconnections, SCO changes, communication routes, audio modes,
and playback-usage transitions are recorded when Android reports them. With root support
enabled, a detailed snapshot is also collected every two minutes, including outside Android
Auto and during calls or Assistant use. These read-only captures do not change audio routing.

**Save Diagnostics** writes a fresh current snapshot and all retained history to one plain
text file in `Downloads/AAARP`. History is streamed without the current snapshot's 32,000-character
limit or loading the whole history into memory. No automatic shareable files are created for
Bluetooth events. The private buffer survives app updates and restarts, and old entries roll
off automatically. Keep the monitor running for ongoing coverage; earlier unrecorded periods
cannot be reconstructed.

Disk use is limited to 128 MiB for the history buffer. The saved report identifies actual
coverage and any loss from that limit, storage failures, or an overloaded writer queue. Recent
logs from older app versions are included intact in a labeled legacy section. Log writes and
exports run in the background; a screen rotation or fold change does not cancel an accepted save.

## Loudness leveling (reducing song-to-song jumps)

"Keep songs at a consistent loudness" treats the volume selected with the phone, earbuds,
steering-wheel controls, or AAARP's volume shortcuts as the listener's master setting.
The leveler does not set, raise, restore, or otherwise fight Android's `STREAM_MUSIC`
volume. If the listener presses a volume button, that new setting remains authoritative.

Leveling happens inside the audio signal. Gentle, Strong, and Max never add signal gain.
They use one stereo-linked, window-RMS stage to reduce louder audio toward a quiet anchor;
a window passes unchanged when neither linked channel drives the detector above that anchor.
Both stereo channels receive the same reduction, so the leveler does not pull a left/right
image toward the center. This internal attenuation is separate from Android's volume setting.
Start music, let the leveler attach, and then choose the listening volume you want.

This is a real-time processor on Android's global audio session. It does not scan tracks,
measure integrated LUFS, read ReplayGain, detect true peaks, or know where one song ends and
the next begins. It is therefore an approximation: it should reduce jumps, but it cannot
guarantee identical perceived loudness for every recording or every output. The off-device
scalar model reduces a representative -28 versus -8 dBFS steady-state RMS gap to 8 dB on
Gentle, no more than 1 dB on Strong, and no more than 0.5 dB on Max. Those are curve
calculations, not PCM measurements, peak-safety proof, or device listening results.

The leveler activates only while Android reports media/game playback. Once active, it stays
attached through ordinary pauses and song changes for up to three minutes so it does not
drop back to unprocessed audio between tracks. With Gentle, Strong, or Max already attached,
a notification, navigation prompt, or UI sound during an existing song-gap hold no longer
tears the leveler down; because session zero is global, that standalone prompt also passes
through the attached processor. A prompt by itself never starts a leveler that was not
already active, and the legacy Gain-only boost is not preserved over a prompt-only gap.
Alarms, calls, ringtones, and Assistant audio still suspend it. If a prompt mixes over active
music, AAARP likewise keeps the song path stable instead of cycling the processor off and
on. **Also level songs outside Android Auto** defaults on so earbuds are leveled while music
is playing before driving.
Changing from earbuds to a car system can still change physical loudness because the two
outputs have different amplifiers and acoustics.

Available profile-specific modes are:

- **Off:** no loudness processing.
- **Gain only:** the legacy flat boost; it makes everything louder but does not match songs.
- **Gentle:** lighter correction that preserves more of each recording's original dynamics.
- **Strong:** the recommended balance for mixed playlists.
- **Max:** the most aggressive matching for very uneven sources.

The reviewed curves are:

| Mode | RMS anchor/threshold | Ratio | Attack | Release | Signal gain |
| --- | --- | --- | --- | --- | --- |
| Gentle | -24 dBFS | 4:1 | 1 ms | 140 ms | zero or negative |
| Strong | -28 dBFS | 24:1 | 1 ms | 100 ms | zero or negative |
| Max | -34 dBFS | 50:1 | 1 ms | 100 ms | zero or negative |

Start on **Strong**. Drop to Gentle if music sounds squashed or pumps audibly; use Max only
when quieter and louder recordings still do not meet closely enough. Lowering the anchor
extends matching to quieter material, but also turns normal music down farther and may leave
too little downstream earbud/car volume. The short release is intended to settle a modeled
loud-to-quiet transition in roughly 700 ms, but it can also react to dynamics within a song;
only real playback testing can validate the vendor audio effect. Each saved Android Auto
profile keeps its own mode. Existing installs and restored legacy backups migrate
automatically: either state of the old experimental dynamics checkbox becomes Strong so an
enabled normalizer actually matches songs. Gain only remains available as an explicit manual
legacy choice. The retired media-volume floor is deleted during migration and is not
available in the interface.

If dynamics processing is unavailable, Gentle, Strong, and Max bypass processing and
report the failure while AAARP retries. They never silently turn into a flat boost.
`LoudnessEnhancer` is used only when **Gain only** is selected explicitly. Avoid stacking
multiple aggressive normalizers unless that combination has been tested on the device,
because two independent levelers can pump or over-correct.

Android Auto sound tweaks are experimental root options. Notification routing tries to move Android's sonification strategy to speaker, earpiece, or the saved Bluetooth target while Android Auto is active, then clears it afterward. The ducking option temporarily blocks SystemUI audio focus while Android Auto is active, and can optionally stay active outside Android Auto while the monitor is running. Notification sounds can also be muted during media playback, with an optional always-on mode for non-Android Auto listening.

Version 0.2.3 serializes root-tweak cleanup and replacement, retries failed applications, and
records a tweak as active only after verified success. Strategy routing requires an advertised
backend with readable routing state; unsupported or ambiguous implementations fail without
blocking Android Auto focus. A missing saved communication target no longer selects another
headset or the phone. See [APK-SOURCE-VALIDATION.txt](APK-SOURCE-VALIDATION.txt) for the original
APK comparison, automated checks, signing limits, and remaining physical tests.

## Android Auto volume controls

The old **AAARP Volume** media shell and its Notification Access relay have been removed. AAARP no longer advertises itself as a media player, so the real music app keeps its own Android Auto card, playback session, steering-wheel commands, and artwork.

The project now builds two separate helper APKs named **Volume −** and **Volume +**. Each helper owns its bold launcher/dock icon. Opening a helper from the full launcher remains a fallback that sends a signature-protected request to AAARP and immediately closes. The helper does not create a media session, request audio focus, inspect notifications, or relay playback.

The project produces four debug APKs:

The current machine uses a new debug certificate for the main app and both helpers. It cannot
update the supplied signed apps in place. Preserve fresh settings and installed APKs before
choosing a signing transition, and follow [DEVICE-MIGRATION.md](DEVICE-MIGRATION.md). A build
does not authorize an uninstall. Keep the original signed Hook 0.6.0 unless intentionally
replacing that separate package too. For a backed-up compatible installation, install the main
app before the helpers.

1. `app/build/outputs/apk/debug/app-debug.apk`
2. `volume-down/build/outputs/apk/debug/volume-down-debug.apk`
3. `volume-up/build/outputs/apk/debug/volume-up-debug.apk`
4. `aa-trust-hook/build/outputs/apk/debug/aa-trust-hook-debug.apk`

Android Auto owns the bottom app dock. Its native four positions are navigation, media, communication, and one additional recent app; it has no public pinning API and stores only one additional recent app. Trust Hook 0.6.0, recovered from the supplied desktop APK, adapts the named third and fourth hotseat views to **Volume +** and **Volume −**, and retains structurally checked profiles for Android Auto 17.3 and 17.4. The navigation and media positions stay intact. This produces Maps / YouTube Music / Volume + / Volume − without adding a fragile fifth view or changing the real music session. Dock taps make one short authenticated call to the already battery-exempt main AAARP package. AAARP queues its existing background volume step and the current map/dashboard screen stays open. Keeping the command bridge in the main package avoids the RedMagic screen-off policy that force-stops the two icon-only helpers. Android Auto still maintains its normal Phone and recent-app state underneath the two displayed substitutions.

This is a private, device-specific prototype. Android Auto has no official volume-utility category, so both helpers use an IoT declaration that does not truthfully fit a phone-volume utility and is not Google Play-review compliant. The LSPosed module is statically scoped only to Android Auto and spoofs install-source trust only for the two exact helper packages. The adaptive hook requires a unique compatible bind method and the expected named views; known profiles also validate class structure before changing the dock. An Android Auto update can still make either path fail closed. Enable the module for Android Auto and reboot before testing a newly installed module. Google's **Unknown sources** developer option does not apply to Car App Library apps. Do not replace the helpers with a media-browser auto-action: Android Auto probes and loads media services without a user tap, which could cause phantom volume changes.

The supplied desktop Trust Hook 0.6.0 uses a different signing certificate from this machine's
debug builds. Keep that original signed hook when updating only the main AAARP app; a recovery
build of the hook verifies the source but cannot replace the installed desktop-signed package
in place. See [APK-RECOVERY.md](APK-RECOVERY.md) for the recovery evidence and distribution details.

Each successful action changes the phone's `STREAM_MUSIC` level. That can affect phone, Bluetooth absolute volume, or Android Auto audio, but it cannot directly control a head unit's separate amplifier/knob volume. With **Use root for diagnostics and volume controls** enabled, AAARP uses one bounded root command; otherwise it uses Android's normal audio API. The routing monitor recognizes shortcut changes as manual choices and does not restore over them.

Platform references: [Android Auto testing and trusted-source rules](https://developer.android.com/training/cars/testing), [Car App Library setup and categories](https://developer.android.com/training/cars/apps/library/set-up-project), [car app lifecycle](https://developer.android.com/training/cars/apps/library/lifecycles), and [`finishCarApp()`](https://developer.android.com/reference/androidx/car/app/CarContext#finishCarApp()).



The audio switcher solutions I found either didn't work with my device (Red Magic 11 Pro) or didn't work on android 16 so hence this project was born and the name, surprisingly, wasn't AI picked, I picked it myself and laughed pretty good at it

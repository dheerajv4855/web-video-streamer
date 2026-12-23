# Device Matrix Test Checklist

Run this checklist before every release candidate. Record the build hash, date, tester, and pass/fail per row.

## Matrix

| Device | OS | Form factor | Cast targets | Owner | Status |
| --- | --- | --- | --- | --- | --- |
| Pixel 6+ (or emulator) | Android 10 (API 29) | Phone | AOSP TV emulator | | [ ] |
| Pixel 6+ | Android 11 (API 30) | Phone | AOSP TV emulator | | [ ] |
| Pixel 6+ | Android 12 (API 31) | Phone | AOSP TV emulator | | [ ] |
| Pixel 6+ | Android 13 (API 33) | Phone | Google TV, Chromecast | | [ ] |
| Pixel 6+ | Android 14 (API 34) | Phone | Google TV, Chromecast | | [ ] |
| Pixel 6+ | Android 15 (API 35) | Phone | Google TV, Chromecast | | [ ] |
| Phone with Android 10–11 | Android 10/11 | Phone | Chromecast (2nd gen or newer) | | [ ] |
| Google TV device (Chromecast with Google TV / Sony / TCL) | Google TV | TV | Cast Connect | | [ ] |
| AOSP Android TV emulator (API 30/33/34) | AOSP TV | TV | Custom receiver | | [ ] |
| Chromecast (2nd gen / 3rd gen / Ultra) | Cast firmware | HDMI dongle | Default Media Receiver | | [ ] |
| Tablet (optional) | Android 13+ | Large screen | TV + Chromecast | | [ ] |

## Per-device checks

### Phone app

- [ ] First launch: no crash, bundled filter lists load, Shields block count increments on an ad-heavy site.
- [ ] Permission prompts: notifications (Android 13+), nearby Wi-Fi / Bluetooth (Android 12/13+), camera for QR pairing. Denying each does not crash; manual IP entry still works.
- [ ] Browser: tab create/switch/close, back/forward, reload, history, bookmarks, find-in-page, downloads (notification appears), incognito clears data, desktop UA mode.
- [ ] Media sniffing: open an HLS test page and a `<video>` MP4 page; detected streams appear with type and title.
- [ ] Pairing: QR scan and manual IP pairing both succeed against the TV receiver; pair survives app restart (token storage encrypted).
- [ ] Direct handoff: stream with no required headers plays on TV without proxy notification persisting.
- [ ] Proxy fallback: stream requiring Referer/Cookie plays via local proxy; controls (play/pause/seek/stop) work.
- [ ] Chromecast: Cast button discovers device, load HLS/MP4, play/pause/seek/volume/stop, reconnect after network blip.
- [ ] Background/foreground: casting continues with screen off; process survives; notification actions work.
- [ ] Rotation/fullscreen/PiP: video keeps position; PiP button enters/exits PiP on Android 8+.
- [ ] Cleartext/LAN: works on Wi-Fi with client isolation disabled; clear error shown when receiver unreachable.
- [ ] Storage/permissions: Android 10 scoped storage download to Downloads succeeds; Android 9 legacy path works.

### TV receiver app

- [ ] Leanback launcher entry, banner, D-pad focus order on every screen.
- [ ] Connection screen: QR renders, address/port shown, pairing code refresh works.
- [ ] Discovery: phone finds TV via NSD and UDP; manual IP fallback works.
- [ ] Playback: HLS adaptive, DASH, MP4; seek, queue, subtitle track selection (WebVTT and converted SRT).
- [ ] Errors: airplane mode shows network error + Retry; HTTP 401/403 shows auth message; DRM stream shows unsupported-DRM message.
- [ ] Cast Connect (Google TV): Cast button from phone launches TV app and plays via receiver.
- [ ] Foreground service keeps receiver alive while casting; stops cleanly on exit.
- [ ] Settings: device name edit, auto-discovery toggle, revoke paired device; revoked phone can no longer control.
- [ ] Sleep/HDMI input switch: session resumes or reports error with retry.

### Cross-cutting

- [ ] Screen reader (TalkBack) pass on mobile; D-pad + TalkBack pass on TV.
- [ ] Large font / display size 200%: no clipped critical controls on mobile.
- [ ] RTL layout (Arabic/Hebrew locale): no overlapping text (desktop browser pages excluded).
- [ ] Network switch Wi-Fi → hotspot mid-session: proxy rebinds or surfaces a clear error; no crash.
- [ ] Battery: 30-minute proxy relay drains within target (see `docs/qa/profiling.md`).

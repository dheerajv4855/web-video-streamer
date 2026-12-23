# Accessibility & Localization Notes

## Accessibility

- Mobile Compose controls use icons with `contentDescription` strings (back, forward,
  home, menu, tabs close, history/bookmark delete, find close, cast button).
- `ToggleRow` is a single focus target: the row is `toggleable(role = Role.Switch)`
  with the `Switch` visual child non-focusable, so TalkBack announces the label,
  state, and on/off role once.
- TV screens preserve D-pad focus order; buttons are TV Material3 `Button`s with
  visible labels and focus styling. The QR image carries a content description.
- Remaining manual checks (see `docs/qa/device-matrix.md`): TalkBack sweep on mobile,
  D-pad + TalkBack on TV, 200% font scale, color contrast of shields/chip states,
  and live-region announcements for pairing status and cast errors.

## Localization

- All user-facing strings live in `app-mobile/src/main/res/values/strings.xml` and
  `app-tv/src/main/res/values/strings.xml` (including download notification title
  and channel name, and diagnostics settings).
- Format strings use positional `%1$s`/`%1$d` placeholders. Add new locales as
  `values-<locale>/strings.xml`; no locale-specific logic is hardcoded in Kotlin.
- Remaining manual check: pseudo-locale (`en-XA`) run to catch truncation/overlap,
  and RTL (`ar`/`he`) mirroring check on mobile and TV.

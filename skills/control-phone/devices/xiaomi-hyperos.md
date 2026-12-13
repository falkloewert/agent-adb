# Xiaomi, Redmi, POCO (HyperOS, MIUI)

## Detection

`adb shell getprop ro.product.manufacturer` is `Xiaomi` (brand `Redmi` or `POCO` in `ro.product.brand`). HyperOS version: `ro.mi.os.version.name` (e.g. `OS3.0`); empty on older MIUI phones, which show `ro.miui.ui.version.name` instead.

## Setup

- In developer options also turn on "Install via USB" and "USB debugging (Security settings)", otherwise `adb install` and taps fail. Both may ask for a Xiaomi account sign-in and a SIM card.
- `adb install` shows an "Install via USB" prompt on the phone that times out after about 10 s. `adb install` then fails with `INSTALL_FAILED_USER_RESTRICTED`: ask the user to watch the phone screen and confirm the prompt, then run `adb install` again.

## Quirks

- Web apps (PWA) cannot be added to the home screen: HyperOS blocks home screen shortcuts per app. Allow it for the browser with `adb shell appops set <package> 10017 allow`.

## Shortcuts

- Cleaning up the home screen: use the launcher's multi-select mode before dragging icons one by one. Long-press an icon, tick several (also inside folders), then "Group" or move them together. Each drag costs a dump and a gesture; one batch move replaces dozens.

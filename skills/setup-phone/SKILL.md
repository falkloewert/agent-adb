---
name: setup-phone
description: >-
  First-time setup of an Android phone or tablet for the control-phone skill: the user only enables developer options and USB debugging, the agent installs the Agent ADB app over USB, grants its permissions, tests the screen edge and switches adb to wireless. Triggers are "set up my phone", "connect my phone", "install agent-adb", "setup-phone", or the control-phone skill finds no device.
---

# Setting up a phone for agent-adb

Already set up and the phone is only not reachable (for example after a restart)? Skip to step 6. Package name of the app: `io.github.falkloewert.agentadb`. Explain each step on the phone in plain words: the user may never have seen developer options.

## Before you start: tell the user what adb means

Read this to the user and get a yes before step 1:
- adb is full access: whoever holds an authorized key can read and control everything on the phone, including screen content and files. Only authorize computers you trust.
- Wireless adb listens on the network. Do not use it on public Wi-Fi; prefer a private network or a VPN like [Tailscale](https://tailscale.com) between computer and phone.
- To cut access later: Settings, Developer options, "Revoke USB debugging authorizations", then turn developer options off.
- Some banking and payment apps refuse to run while developer options are on.
- The app itself goes online only when the owner taps "Check" under Update (it asks GitHub for a new release). It only draws the edge and bubble, plays announcements and shows notifications.

## 1. The user enables USB debugging

1. Settings, About phone, tap "Build number" seven times (on some brands it is under Software information). Enter the PIN if asked.
2. Settings, System, Developer options: turn on "USB debugging".
3. Connect the phone by USB to the computer the agent runs on. On the phone, confirm "Allow USB debugging?" and tick "Always allow from this computer".

Check: `adb devices` lists the phone as `device`. `unauthorized`: the prompt on the phone was not confirmed, unplug and plug in again. Nothing listed: try another cable (charge-only cables have no data lines). Requirements on the computer: `adb` (Android platform-tools) and `python3`. Linux shows `no permissions`: the user's account needs udev rules for Android devices (Debian/Ubuntu: `sudo apt install android-sdk-platform-tools-common`, then plug in again).

Once the phone shows as `device`: read the matching file in [control-phone/devices/](../control-phone/devices/) (by `adb shell getprop ro.product.manufacturer`), its "Setup" section lists extra switches and prompts, e.g. on Xiaomi.

## 2. Install the app

```
apk=$(mktemp -d)/agent-adb.apk
curl -fLo "$apk" https://github.com/falkloewert/agent-adb/releases/latest/download/agent-adb.apk
# Optional: verify signing certificate SHA-256 before installing (10:C5:0B:41:CC:9B:14:8E:69:BA:EC:1C:13:66:2E:A3:3B:24:B1:86:47:59:BE:AC:A5:71:91:AC:A3:8A:17:C5)
keytool -printcert -jarfile "$apk" | grep -i SHA256
adb install -r "$apk"
```

`INSTALL_FAILED_USER_RESTRICTED`: an unconfirmed install prompt on the phone (Xiaomi, see its device file). Ask the user to watch the screen and run `adb install` again.

The download fails: show the user the [releases page](https://github.com/falkloewert/agent-adb/releases). The release notes name the signing certificate's SHA-256.

## 3. Grant permissions

```
adb shell appops set io.github.falkloewert.agentadb SYSTEM_ALERT_WINDOW allow
adb shell pm grant io.github.falkloewert.agentadb android.permission.POST_NOTIFICATIONS
adb shell cmd notification allow_dnd io.github.falkloewert.agentadb   # optional: silences notification banners while the agent taps
```

The first two lines only allow what the app needs: drawing over other apps (edge and bubble) and notifications (questions, "done"). The third lets the app turn on its own Do Not Disturb mode "Agent working" while the agent taps (calls still ring); skip it if the owner does not want that. The second line is for Android 13 and newer; on Android 11 and 12 notifications are allowed by default and `pm grant` fails, skip it there (`adb shell getprop ro.build.version.sdk` below 33). Without notifications only the notification is missing, the bubble still works.

Optional, ask the user first: `agent-adb ui on` turns on the app's accessibility service, which makes reading and tapping screen elements (`agent-adb ui`) several times faster than uiautomator. It is added to the list of enabled accessibility services (others stay on) and shows up under Settings, Accessibility, where the user can turn it off; `agent-adb ui off` does the same.

## 4. Test the edge

The user unlocks the phone first: overlays are invisible on the lock screen.

```
adb shell am start-foreground-service -n io.github.falkloewert.agentadb/.RandDienst --es zustand arbeitet --ez imbild true
shot=$(mktemp -d)/edge.png; adb exec-out screencap -p > "$shot"
adb shell am start-foreground-service -n io.github.falkloewert.agentadb/.RandDienst --es zustand aus --ez imbild false
```

`--ez imbild true` puts edge and bubble into the screenshot; the app normally keeps them out of screenshots and videos.

Look at the screenshot: a blue edge must be visible. Ask the user whether they see it too. Alternatively the user opens the app "Agent ADB" and goes to "Look → Bubble and edge", where the live test runs automatically.

## 5. Language

Create `~/.config/agent-adb/config.env` with mode 600 only if it does not exist yet (`mkdir -p ~/.config/agent-adb; [ -e ~/.config/agent-adb/config.env ] || install -m 600 /dev/null ~/.config/agent-adb/config.env`; never overwrite it, it may hold other settings) and set the line `LANGUAGE=de` if the phone language is German (`adb shell getprop persist.sys.locale` starts with `de`; empty on some phones, then `adb shell getprop ro.product.locale`), otherwise `LANGUAGE=en`. The app follows the phone language by itself; `LANGUAGE` sets the language of notifications and announcements, so both match.

## 6. Switch to wireless (optional)

Without this step everything works over USB as long as the cable is plugged in, no `DEVICE` needed. For wireless, over USB, while the phone is in the same network as the computer:

```
adb shell ip -f inet addr show wlan0     # phone IP after "inet"
adb tcpip 5555
adb connect <phone-ip>:5555
```

Unplug USB, then check `adb devices` again. Add the device to `~/.config/agent-adb/config.env`:

```
DEVICE=<phone-ip>:5555
```

Limits:
- `adb tcpip 5555` is lost when the phone restarts, see "After a phone restart" below.
- Unverified: whether "Wireless debugging" (Android 11+) can be switched on over USB without the pairing step. Do not promise it; if you try, tell the user it is an experiment.
- The phone IP changes between networks. With Tailscale on both devices use the phone's Tailscale IP instead; then adb also works over mobile data.

### Keep "Wireless debugging" off, and why you still need it once

Tell the user this before they start, in plain words:

- `adb tcpip 5555` does not need the "Wireless debugging" switch. Port 5555 keeps working with the switch off (checked on a Pixel with Android 17 and a Xiaomi tablet with HyperOS 3; other phones may differ, test it).
- With the switch on, Android asks "Allow wireless debugging on this network?" in every new Wi-Fi and turns it off again whenever the network changes. That is annoying in town and opens one more door. So leave it off in daily use.
- The catch: a restart closes port 5555, and only a computer that is already connected can open it again. After a restart "Wireless debugging" is the one door that opens it again. The agent cannot do that step alone, the user has to.

Set this up once, ahead of time (the agent cannot do it, Android blocks adding Quick Settings tiles over adb):
1. Settings, Developer options, "Quick settings developer tiles", turn on "Wireless debugging". Then edit the Quick Settings panel and drag the new tile in.
2. Make sure the computer is paired once with "Pair device with pairing code" (`adb pair <ip>:<pair-port> <code>`). Without pairing, only the USB route below works.

After a phone restart (the phone must be on Wi-Fi; Wireless debugging does not open a port on mobile data only):
1. The user taps the "Wireless debugging" tile. In an unknown Wi-Fi Android asks once whether to allow it: "Allow", leave "always allow" off. It may ask more than once in a row.
2. The agent reads the port under Developer options, "Wireless debugging" (it changes every time) or with `adb mdns services`, then runs `adb connect <ip>:<port>`, `adb tcpip 5555`, `adb connect <ip>:5555`.
3. Turn the switch off again (tile, or `adb shell settings put global adb_wifi_enabled 0`). Port 5555 stays.

Never re-pair a phone that only lost its connection. No Wi-Fi and no pairing: plug in USB and run `adb tcpip 5555`.

## 7. Done

Run a short session from skill control-phone: `agent-adb start "Testing the setup"`, `agent-adb adb shell input keyevent KEYCODE_WAKEUP`, `agent-adb end`. The user should see the grey bubble, the countdown, the blue edge and finally "done".

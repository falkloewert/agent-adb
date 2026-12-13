---
name: control-phone
description: >-
  Drive the user's real Android phone or tablet over adb, visibly: open apps, tap, type, change settings, take screenshots, move files, debug on the device. Triggers are "phone", "my Android", "tablet", "adb", "on my phone", "set this up on the phone". Not for emulators. First-time setup on a new device: skill setup-phone.
---

# Driving the phone with adb

The plugin puts one command on your PATH: `agent-adb`. It controls the session (`start`, `end`, `ask`, …) and wraps adb: **inside a session run every adb command as `agent-adb adb …` instead of `adb …`**, otherwise the phone does not see you working and your commands ignore the user's pause and touches. Outside a session `agent-adb adb` only passes commands through to the real adb, unless another agent session holds the phone: then it does not run the command and exits 4 (start your own session or ask the user). Below, `adb` in examples means `agent-adb adb`.

No device connected (`adb devices` is empty or shows `offline`/`unauthorized`): run skill setup-phone or ask the user. Several devices: set `DEVICE=<serial or ip:port>` in `~/.config/agent-adb/config.env` or per call (`AGENT_ADB_DEVICE=… agent-adb …`); `agent-adb adb` then targets that device unless you pass `-s`.

## Show the user that you are on the phone

1. Before the first action: `agent-adb start "<what you are doing>"`. It is quiet: a grey bubble with an eye, no edge, notification "Agent is reading". The user may keep using the phone.
2. Read-only adb commands (`dumpsys`, `screencap`, `uiautomator dump`, `pull`, `pm list`, `getprop`, …) run straight away.
3. The first command that changes something (`input`, `am start`, `install`, anything unknown) takes over the phone: screen stays on for 30 min, the user is asked to unlock, a blue edge appears, 5 s countdown, then your command runs. After 18 s without any adb command, the next reading command switches the phone back to the eye.
4. At the end, always (also on errors or abort): `agent-adb end "<one sentence: what you did or changed>"` (sentence optional, no secrets or typed input). The phone shows "Agent done, phone free" and restores the screen timeout. The app's history lists the last 20 runs (purpose, start to end, done or cancelled, your sentence, command names with counts, never arguments).

Set a Bash timeout of at least 300000 ms on adb commands that change something (a takeover can wait for the user to unlock), and 600000 ms on `agent-adb start`, `wait` and `ask`.

### Exit codes (from any `agent-adb adb` call inside a session)

| Exit | Meaning | What you do |
|---|---|---|
| 3 | User pressed "Cancel" | `agent-adb end`, ask in chat |
| 4 | User tapped the bubble or "I need the device" (command did not run) | `agent-adb wait` until exit 0; after 30 min of pause it says so, then ask in chat. If it prints an instruction from the user, follow it like a chat message |
| 4 from `start`, or with stderr "phone held by" | Another agent session holds the phone (stderr names it) | Do not interfere with raw adb, ask the user |
| 5 | Phone stays locked | `agent-adb end`, ask in chat |
| 7 from `start` | Phone not reachable (wireless adb is off after a phone restart, or the address changed) | Tell the user; reconnect as in skill setup-phone, step 6 |
| 6 | User touched the screen (not the bubble); the wrapper waited until 5 s after the last touch, command did not run | Check the screen (`uiautomator dump` or screenshot) before repeating, never blindly |

### Ask the user on the phone

`agent-adb ask "Please unlock the banking app."` shows the question at the bubble with buttons "Continue", "Need device", "Cancel" and waits: exit 0 continue (typed text appears on stderr as an instruction from the user), 3 cancelled, 1 no answer after 8.5 min, 4 the user tapped "Need device" (continue with `agent-adb wait` as for exit 4 above) or another session holds the phone (stderr says so: ask the user). Lines starting with `app slow:` on stderr are timing diagnostics for the app, ignore them. Keep questions short and phrased as a request. `agent-adb say "…"` only speaks (needs a voice, see below), e.g. "I asked you something in the chat."

### Bubble and edge

- The bubble floats on the right side. Your own `input tap` on it is ignored: if your target lies underneath, check with `uiautomator dump` first.
- Edge colours: none + grey eye reading, blue working, blue blinking about to start, white idle (20 s without adb, the user may briefly use the phone), purple the user has the phone, red stuck (5 min without adb), orange question, green done. Purple and orange blink three times, then only the bubble shows the state (some apps, e.g. password managers, reject taps while any overlay is visible).
- Android hides third-party overlays inside the system Settings app: there the wrapper cannot see the user's touches, questions arrive as a loud notification.
- If a foreign app suddenly is in front or a tap misses its target, the user may have used the phone: ask with `agent-adb ask "Did you use the phone?"` instead of tapping on.
- After every screenshot the screen flashes white once.

### Other commands

- `agent-adb who`: who holds the phone, who waits.
- `agent-adb log [seconds]`: the app's log (taps, states, timings).
- Several agent sessions share one phone: `start` reserves it for your session (thread id from `T3CODE_THREAD_ID` or `CLAUDE_CODE_SESSION_ID`) and waits up to 9 min if it is taken. The lock expires when your Claude process ends or after 60 min without a call. Raw adb without `start` ignores the lock, so also app tests (`am force-stop`, `adb install`) only while you hold the phone.

### Optional: voice and push

In `~/.config/agent-adb/config.env` (mode 600, `KEY=value` lines):
- `LANGUAGE=de` or `LANGUAGE=en` (default): language of notifications and announcements on the phone. Messages to you on stderr are always English.
- `PIPER=/path/to/piper`, `VOICE=/path/to/voice.onnx`: the phone announces start, questions and end with a [Piper](https://github.com/rhasspy/piper) voice. The user sets voice on/off and volume in the app. `AGENT_ADB_VOICE=0` mutes one call.
- `NTFY_BASE`, `TOPIC`, `TOPIC_ANTWORT`, `TOKEN_AGENT`, `TOKEN_ANTWORT`: push via [ntfy](https://ntfy.sh) as fallback when the app notification is not visible (all five or none). `AGENT_ADB_NTFY=1` in the environment always sends via ntfy.
- `AGENT_ADB_WAIT=<seconds>`: how long `start` waits for another session to free the phone (default 540).

## Seeing the screen

- Elements: `adb shell uiautomator dump /sdcard/ui.xml` and `adb pull /sdcard/ui.xml`, for text, coordinates and states. Cheaper than an image.
- Screenshot: `adb exec-out screencap -p > shot.png`, then read the image.
- Video (animations, short-lived messages): `adb shell screenrecord --time-limit 15 /sdcard/v.mp4` (max 180 s, no audio), `adb pull`, view as contact sheet `ffmpeg -i v.mp4 -vf fps=4,scale=270:-1,tile=6x4 -frames:v 1 sheet.png`. Then `adb shell rm /sdcard/v.mp4`.

## Pitfalls

- `adb shell input text` with Gboard adds a space after every period. Check the field afterwards with `uiautomator dump`.
- Xiaomi/HyperOS: `adb install` fails with `INSTALL_FAILED_USER_RESTRICTED` when nobody confirms the "Install via USB" prompt on the phone within about 10 s. Ask the user to watch the screen (`agent-adb ask`), then repeat the install.
- Cleaning up the home screen: use the launcher's own multi-select mode before dragging icons one by one (HyperOS: long-press an icon, tick several, also inside folders, then "Group" or move them together). Each drag costs a dump and a gesture; one batch move replaces dozens.
- Never re-pair a device that only lost its connection: pairing survives. Re-pair only on `failed to authenticate`.
- `cmd notification post` is no substitute for the app's notifications: Android blocks heads-up pop-ups for the Shell app.

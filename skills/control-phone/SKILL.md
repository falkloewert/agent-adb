---
name: control-phone
description: >-
  Drive the user's real Android phone or tablet over adb, visibly: open apps, tap, type, change settings, take screenshots, move files, debug on the device. Triggers are "phone", "my Android", "tablet", "adb", "on my phone", "set this up on the phone". Not for emulators. First-time setup on a new device: skill setup-phone.
---

# Driving the phone with adb

The plugin puts one command on your PATH: `agent-adb`. It controls the session (`start`, `end`, `ask`, …) and wraps adb: **inside a session run every adb command as `agent-adb adb …` instead of `adb …`**, otherwise the phone does not see you working and your commands ignore the user's pause and touches. Outside a session `agent-adb adb` only passes commands through to the real adb, unless another agent session holds the phone: then it does not run the command and exits 4 (start your own session or ask the user). Below, `adb` in examples means `agent-adb adb`.

No device connected (`adb devices` is empty or shows `offline`/`unauthorized`): run skill setup-phone or ask the user. Several devices: set `DEVICE=<serial or ip:port>` in `~/.config/agent-adb/config.env` or per call (`AGENT_ADB_DEVICE=… agent-adb …`); `agent-adb adb` then targets that device unless you pass `-s`.

## Device-specific notes

Phone makers change Android in ways that matter for adb. Once per device: `adb shell getprop ro.product.manufacturer` and `ro.product.model`, then read only the matching file in [devices/](devices/) (one per device family, e.g. `xiaomi-hyperos.md`). No matching file: this skill alone is enough.

## Show the user that you are on the phone

1. Before the first action: `agent-adb start "<what you are doing>"`. It is quiet: a grey bubble with an eye, no edge, notification "Agent is reading". The user may keep using the phone.
2. Background commands (`dumpsys`, `pull`, `push`, `install`, `pm list`, `getprop`, `logcat`, …) run straight away and keep the grey eye.
3. The first command that needs the screen (`screencap`, `uiautomator`, `agent-adb ui`, `input`, `am start`, `am broadcast`, `cmd activity start-activity`, `settings put`, …) takes over the phone: screen stays on for 30 min, the user is asked to unlock, a blue edge appears, 5 s countdown, then your command runs. Once the edge has turned white (15 s without any adb command), the next reading command switches the phone back to the eye. Screenshots and screen recordings never show the bubble or the edge (`AGENT_ADB_OVERLAY=1` keeps them in; before Android 13 recordings still show them). While `screenrecord` runs, the phone shows “Recording screen”.
4. Right after your last step on the phone, not at the end of your whole task (also on errors or abort): `agent-adb end "<one sentence: what you did or changed>"`; `start` again if you need the phone later (sentence optional, no secrets or typed input). The phone shows "Agent done, phone free" (if the screen was active; pure background/read-only runs end quietly without announcement) and restores the screen timeout. The app's history lists the last 20 runs (purpose, start to end, done or cancelled, your sentence, command names with counts, never arguments).

Set a Bash timeout of at least 300000 ms on adb commands that change something (a takeover can wait for the user to unlock), and 600000 ms on `agent-adb start`, `wait` and `ask`.

### Exit codes (from any `agent-adb adb` call inside a session)

| Exit | Meaning | What you do |
|---|---|---|
| 3 | User pressed "Disconnect" | `agent-adb end`, ask in chat |
| 4 | User tapped the bubble or "I need the device" (command did not run) | `agent-adb wait` until exit 0; after 30 min of pause it says so, then ask in chat. If it prints an instruction from the user, follow it like a chat message |
| 4 with stderr "screen held by" or package conflict | Another agent session holds the screen (or the package conflicts with it) | Call `agent-adb wait` (Bash timeout 600000 ms) or ask the user; do not interfere with raw adb |
| 5 | Phone stays locked | `agent-adb end`, ask in chat |
| 7 from `start` | Phone not reachable (wireless adb is off after a phone restart, or the address changed) | Tell the user; reconnect as in skill setup-phone, step 6 |
| 6 | User touched the screen (not the bubble); the wrapper waited until 5 s after their finger left the screen (also during long swipes), command did not run | Check the screen (`agent-adb ui tree` or screenshot) before repeating, never blindly |
| 9 | No `agent-adb start` in this session, or the run expired (20 min without a phone command: the app ended it by itself) | `agent-adb start` again, then repeat the command |
| 8 | Same touch, but the command was a check (`screencap`, `uiautomator`, `agent-adb ui tree`/`wait`): it ran anyway (`ui tap`/`long`/`drag`/`gesture` exit 6 instead and do nothing) | Look at what you got, then go on |

### Ask the user on the phone

`agent-adb ask "Please unlock the banking app."` shows the question at the bubble with buttons "Continue", "Need device", "Disconnect" and waits: exit 0 continue (typed text appears on stderr as an instruction from the user), 3 disconnected, 1 no answer after 8.5 min, 4 the user tapped "Need device" (continue with `agent-adb wait` as for exit 4 above) or another session holds the phone (stderr says so: ask the user). Lines starting with `app slow:` on stderr are timing diagnostics for the app, ignore them. Keep questions short and phrased as a request. `agent-adb say "…"` only speaks (needs a voice, see below), e.g. "I asked you something in the chat."

### Bubble and edge

- The bubble floats on the right side. Your own `input tap` or `ui tap` on it is ignored: if your target lies underneath, check with `agent-adb ui tree` first (the tree never contains the bubble).
- Edge colours: none + grey eye reading, blue working, blue blinking about to start, white idle (15 s without adb, the user may briefly use the phone), purple the user has the phone, orange question, green done. After 3 min without adb the app quietly goes back to the grey eye (screen timeout restored, your next screen command counts down again); after 20 min it ends the run by itself (next command: exit 9).
- A long press on the eye opens a card for the user: who is working (thread, since, purpose), a message to you (arrives with your next adb command as an instruction from the user) and "Disconnect agent". Orange blinks three times and purple flashes once briefly, then only the bubble shows the state (some apps, e.g. password managers, reject taps while any overlay is visible).
- Android hides third-party overlays inside the system Settings app. With the accessibility service on (`agent-adb ui on`) the edge and bubble stay visible there and touches still count; only the expanded card is missing, so questions arrive as a loud notification. Without it the wrapper cannot see the user's touches there.
- If a foreign app suddenly is in front or a tap misses its target, the user may have used the phone: ask with `agent-adb ask "Did you use the phone?"` instead of tapping on.
- After every screenshot the screen flashes white once and a pill "Screen captured" shows at the bottom for about 3 seconds (not touchable, disappears on touch).

### Other commands

- `agent-adb who`: who holds the screen, who runs in the background, who waits.
- `agent-adb log [seconds]`: the app's log (taps, states, timings).
- Several agent sessions share one phone: `start` registers your session in the background immediately (grey eye, no queue), so multiple sessions can read, push/pull files, or install unrelated apps in parallel (installs serialize briefly via a local lock; installing/uninstalling the overlay app or a package used/open in an active screen session still exits 4). The exclusive screen lock is only taken on the first screen command (waits up to 90 s automatically), `ask`, `wait`, or `start --screen` (waits up to 9 min). Locks expire when your Claude process ends or after 20 min without a call. Raw adb without `start` ignores the lock, so also app tests (`am force-stop`, `adb install`) only while you hold the phone.

### Optional: voice and config

In `~/.config/agent-adb/config.env` (mode 600, `KEY=value` lines):
- `LANGUAGE=de` or `LANGUAGE=en` (default): language of notifications and announcements on the phone. Messages to you on stderr are always English.
- `PIPER=/path/to/piper`, `VOICE=/path/to/voice.onnx`: the phone announces start, questions and end with a [Piper](https://github.com/rhasspy/piper) voice. The user sets voice on/off and volume in the app. `AGENT_ADB_VOICE=0` mutes one call.
- `AGENT_ADB_WAIT=<seconds>`: how long `start` waits for another session to free the phone (default 540).

## Seeing the screen

- Elements: `agent-adb ui tree` lists what is on screen, one line each (bounds, text, desc, id, states). Cheaper than an image.
- Tap by element instead of coordinates: `agent-adb ui tap "text=Wi-Fi|WLAN"` (also `id=…`, `desc=…`; exact match first, then contains; alternatives with `|` cover languages), `ui long <sel> [ms]`, `ui type [<sel>] "<text>"` (see Pitfalls), `ui drag <sel|x,y> <sel|x,y|edge=right> [hold=ms]` (press, move, hold at the target, release: moving icons between home screen pages), `ui wait <sel> [s]`, `ui gesture "x,y,ms;x,y,ms"` for raw waypoints. `agent-adb ui` without arguments shows the details.
- Fast only with the app's optional accessibility service: `agent-adb ui on` adds it to the enabled services (others stay), `ui off` removes it, `ui status` says "active" or "not active". Measured on a Pixel over Tailscale: tree 0.5–0.7 s, tap by text 0.7–0.8 s; without the service the same commands fall back to uiautomator and `input` (tap about 4 s, `drag` without the hold, no `gesture`). Ask the user before `ui on`: it is a system permission and they will see it under Settings, Accessibility.
- No useful tree in games, canvas apps, camera previews; WebViews fill in late. Then screenshot and coordinates.
- Screenshot: `adb exec-out screencap -p > shot.png`, then read the image.
- Video (animations, short-lived messages): `adb shell screenrecord --time-limit 15 /sdcard/v.mp4` (max 180 s, no audio), `adb pull`, view as contact sheet `ffmpeg -i v.mp4 -vf fps=4,scale=270:-1,tile=6x4 -frames:v 1 sheet.png`. Then `adb shell rm /sdcard/v.mp4`.

## Saved flows

A flow replays a known path through the UI in one call, without a model round per tap.
- `agent-adb flow list`: flows for this device (manufacturer and app match), one line each. `agent-adb flow <name> [param=value …]` runs one. Every step goes through the wrapper, so pause, touches and the lock work as usual. A failing step stops the flow: stderr names the step number, the exit code is that step's (1 element not found, 6/8 the user touched the screen, 3/4/5 as above). Then check the screen and continue by hand.
- Save your own after you found a reliable path: `~/.config/agent-adb/flows/<name>.json`. Never add flows to the plugin yourself, that is a reviewed manual step.
- Format: `{"description": "…", "manufacturer": ["Google"], "package": "com.android.settings", "params": ["msg"], "steps": [...]}` (only `steps` is required). Steps, one key each: `{"start": {"action": "android.settings.WIFI_SETTINGS"}}` (or `package`, `component`; opens fresh), `{"wait": <sel>, "max_s": 5}`, `{"tap": <sel>}`, `{"long": <sel>, "ms": 800}`, `{"drag": <sel>, "to": <sel>}` or `"edge": "right"` with `"hold_ms": 1000`, `{"text": "msg"}` (puts the call's `msg=…` into the focused field like `ui type`, without the keyboard; texts never go into the file), `{"key": "BACK"}`. `tap`, `long` and `drag` wait up to `max_s` (default 5) for their target. Selector: `{"id": "switchWidget", "text": ["WLAN", "Wi-Fi"], "desc": […], "checked": true}`, id is tried first, then text, then desc, all exact. No coordinates, no shell: an unknown key rejects the whole file before anything runs.
- Example: [flows/wifi-off.json](flows/wifi-off.json).

## Pitfalls

- Enter text with `agent-adb ui type [<sel>] "<text>"` (no selector: the focused field), never `adb shell input text`: the accessibility service puts the text straight into the field without the keyboard (no autocorrect, no space after periods, umlauts work), replaces the content, checks it and falls back to pasting via the clipboard. `input text` goes through the keyboard: Gboard adds a space after every period, autocorrects and drops non-ASCII characters.
- Never re-pair a device that only lost its connection: pairing survives. Re-pair only on `failed to authenticate`.
- `cmd notification post` is no substitute for the app's notifications: Android blocks heads-up pop-ups for the Shell app.

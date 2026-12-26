# agent-adb

A [Claude Code](https://claude.com/claude-code) plugin that lets the agent drive your real Android phone over adb, and shows it on the phone while it does:

- a floating bubble: grey eye while the agent only reads, a countdown before it takes over, spinning while it works
- a glowing screen edge in the state's colour (blue working, white idle, purple paused, orange question, green done; after 3 min without a command it goes quietly back to the eye, after 20 min it ends the run by itself)
- tap the bubble to pause the agent, type an instruction, continue or cancel
- the agent asks you on the phone when it needs you (unlock, password, 2FA) and waits for your answer
- touching the screen yourself makes the agent wait and re-check the screen instead of tapping blindly
- several agent sessions take turns instead of fighting over the phone
- optional spoken announcements with a local [Piper](https://github.com/rhasspy/piper) voice, optional push via [ntfy](https://ntfy.sh)

## Install

Requirements: an Android phone or tablet with Android 11 or newer, and on the computer Claude Code runs on (Linux or macOS; Windows is untested):
- `adb` from the Android platform-tools: `sudo apt install adb` (Debian, Ubuntu), `brew install --cask android-platform-tools` (macOS), or the [official download](https://developer.android.com/tools/releases/platform-tools)
- `python3` 3.8 or newer

In Claude Code:

```
/plugin marketplace add falkloewert/agent-adb
/plugin install agent-adb@agent-adb
/reload-plugins
```

Then ask Claude: "Set up my phone for agent-adb." The skill `setup-phone` walks you through it. You only switch on developer options and USB debugging and plug in the cable; the agent installs the app, grants its permissions, tests the edge and, if you like, switches adb to wireless (USB works too).

Claude Code asks before each new kind of command. You can allow `agent-adb` permanently, but remember that adb is full access to your phone.

## How it works

| Part | What it does |
|---|---|
| Android app (`app/`) | Draws edge and bubble, shows questions and notifications, plays announcements. Goes online only when you tap "Check" under Update. APK on the [releases page](https://github.com/falkloewert/agent-adb/releases). |
| `agent-adb` (`bin/`) | Starts and ends a session (`start`, `end`), asks questions (`ask`), holds the lock between agent sessions. |
| `agent-adb adb …` | While a session runs, every adb command through this wrapper sends a heartbeat to the app and first checks whether you paused, cancelled or touched the screen. Outside a session it passes commands through to the real adb. |
| `agent-adb ui …` | Reads the elements on screen and taps, long-presses or drags them by text or id. Fast with the app's optional accessibility service (`agent-adb ui on`), otherwise through uiautomator. Goes through the same wrapper. |
| Skills | `control-phone` (how to drive the phone), `setup-phone` (first-time setup). |

Configuration (optional) lives in `~/.config/agent-adb/config.env`: `DEVICE` (device serial or `ip:port`, otherwise the only connected device), `LANGUAGE` (`en` or `de`, language on the phone), `PIPER` and `VOICE` (Piper binary and voice model), and five ntfy values. Details in the [control-phone skill](skills/control-phone/SKILL.md).

## Add your device

Phone makers change Android in ways that trip up the agent (extra switches, prompts, launcher quirks). Such knowledge lives as plain text in [skills/control-phone/devices/](skills/control-phone/devices/), one file per device family; the agent reads only the file that matches the connected phone. Yours is missing or incomplete? Copy this template to `<maker>-<os>.md` (e.g. `samsung-oneui.md`), fill in what you found, and send a pull request:

```markdown
# <Maker> (<OS name>)

## Detection
`ro.product.manufacturer` value, and the property that tells the OS version.

## Setup
Extra switches in developer options, prompts during `adb install`, anything setup-phone must know.

## Quirks
What behaves differently from stock Android over adb, and the workaround.

## Shortcuts
Built-in modes that save many steps (e.g. multi-select on the home screen).
```

Only text, no code: device files never run anything on the phone.

## Building the app yourself

The release APK is built from `app/`. To build it yourself you need JDK 17, the Android SDK (compile SDK 37) and Gradle 9: `gradle assembleRelease`. Without a signing key Gradle signs with your local debug key; such an APK cannot update one installed from the releases page (uninstall first).

## Security

adb is full access to the phone. The optional accessibility service adds nothing adb could not already do; it only answers requests that come over adb (the receiver requires the `DUMP` permission: the adb shell has it, normal apps do not; some preinstalled system apps may) and has no event handling of its own. Only authorize computers you trust, keep wireless adb off public Wi-Fi (a private network or a VPN such as Tailscale is safer), and revoke USB debugging authorizations in developer options when you stop using it. Some banking apps refuse to run while developer options are on, or while an accessibility service is enabled: turn it off with `agent-adb ui off`.

Tip for wireless use: leave "Wireless debugging" off day to day (Android asks about it in every new Wi-Fi) and let `adb tcpip 5555` carry the connection. After a phone restart you tap the developer tile "Wireless debugging" once so the agent can reopen port 5555; the steps are in the [setup-phone skill](skills/setup-phone/SKILL.md).

## Credits

The app's look (bubble, permission tiles, card groups) follows [Essentials](https://github.com/sameerasw/essentials) by Sameera Sandakelum (MIT).

## License

[MIT](LICENSE)

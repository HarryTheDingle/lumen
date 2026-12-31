# Lumen on Harry's LG TV (rooted, webOS 6)

Scripts for the LG OLED C1 with the Mi Box on HDMI 1. They run as root, installed over the TV's root telnet (port 23):
`/home/root/lumen-mibox/` holds the scripts, `/var/lib/webosbrew/init.d/` starts them, and lginputhook
(Homebrew Channel) binds the remote's buttons in `/home/root/.config/lginputhook/keybinds.json`.

- `mibox/adbsend.js`: sends one shell command to the Mi Box over network adb (Node 8). Its key, `tvkey`, stays on the
  TV and is never committed. `box-ip` on the TV holds the Mi Box's address.
- `mibox/50-mibox-input`: opens HDMI 1 at start-up and on every wake (standby or screen off), watching for a minute as webOS settles; logs power changes and what it did to `/var/lib/webosbrew/mibox-input.log`.
- `mibox/home-key.sh`: Home (773). On HDMI 1 it opens Lumen Launcher; elsewhere, LG's Home.
- `voice/lumen-voice.js` + `voice/60-lumen-voice`: the voice service on port 7171. It listens through the Magic Remote
  (LG's own speech recognition). Lumen stopped using it on 2026-12-31 (the Mi Box's own remote has the mic); the setting it writes, `lumen_tv_voice`, now only tells CecHold where the TV is.
- `voice/mic-key.sh`: the mic button (428). In Lumen it sends lumen://listen; elsewhere on the Mi Box it fills in Lumen
  Launcher's search; elsewhere on the TV, LG's own voice control.

## OK's real presses (remote/)

Over HDMI-CEC the LG sends a held OK as a tap, ~0.43 s of nothing, then repeats. `remote-keys.js` (started by
`70-remote-keys` from `/var/lib/webosbrew/init.d`) follows lginputhook's log, which has every button's real down and up,
and streams OK's presses on port 7172 (box-ip only). Lumen and Lumen Launcher (`CecHold`) connect to it: a tap acts the
moment it's let go, a press still down after 0.45 s is a hold, and the TV's repeats are dropped. Without the stream
they fall back to the taps' timing (each tap waits ~0.5 s). Holding Settings for LG's full settings is LG's own.

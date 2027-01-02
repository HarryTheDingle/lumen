# Lumen

Lumen 3 has three apps from this repo: Android TV (`tv/`), Android phones, the Pixel Fold and tablets (`phone/`), and
iPhone and iPad (`ios/`). Underneath them is one shared engine (`engine/`, Kotlin Multiplatform; iOS uses it as
LumosEngine.xcframework).

## A feature goes to every app

When something is added or changed, it goes to all three apps in the same piece of work, unless Harry says it's for one
app only. Don't wait to be asked to port it.

- **Logic goes in the engine.** Lists, wording, defaults and rules that every app needs belong in `engine/`, so each app
  only draws them. Settings show the pattern: `engine/.../SettingDefs.kt` is the one list, and the TV, phones and iOS
  all read it.
- **Code shared between the Android apps lives in one place.** That is `tv/src/main` (the player, Live TV) and
  `tv/src/shared` (Stremio.kt, Engine.kt), and the phone app builds from them. A fix there reaches the TV and the phones.
- **Where the apps differ, iOS wins** for the phone and tablet apps. The TV follows Apple TV's app (see the TV notes in
  PORTING.md).
- **Check each app.** Build and run all three: the TV emulator or test box, the phone emulator (Pixel, Fold and tablet
  sizes), and the iOS simulator. Say which ones weren't checked.
- **When a feature can't go everywhere** (a TV has no touch, the iPhone's player can't draw something yet), add it to
  FEATURES.md with the reason, so the gap stays known.

FEATURES.md lists what is in which app. Update it in the same commit as the feature.

## Rules

- Nothing on screen says "Lumos".
- Versions are x.y.z only.
- Never commit keys (`*.jks`, `*keystore.properties`).
- Each release: the phone's version follows the TV's (`phone/build.gradle.kts`). `./release-files.sh` builds both and
  puts the six files to attach in `build/release`: `lumen-tv.apk`, `lumen-phone.apk`, and two `.dm` files for each.
  Attach all six from the same run: the `.dm` files are what stop the app stuttering after an update.
  Ask Harry before a TV or Android release; iOS SideStore updates can go out freely.

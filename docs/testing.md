# Testing FFX and FFX-2 on your device

This is an early test version of FINAL FANTASY X and X-2 (HD Remaster, PC) running natively on Android,
made for the AYN Thor.
The app contains no part of the game. You bring your own copy, and the app makes the game from it on
your device.

## What you need

- An AYN Thor, AYN Odin 3 or Retroid Pocket Nova. FFX-2 has only been tried on the Thor. Other arm64 devices with Android 11 or newer
  and Vulkan 1.3 may work.
- Your own copy of *FINAL FANTASY X/X-2 HD Remaster* from Steam or GOG, up to date and unmodified.
- Free space for FFX with **Play from here**: your files (21 GB, on the device, an exFAT SD card or a USB drive), about 1 GB more, and
  5 GB free on the device while it builds. With **Copy into the app**: about 45 GB while installing, 23 GB after.
- The charger. The build takes about 4 to 8 minutes a game on the Thor (longer if the app falls back to its
  older way of building) and makes the device warm: leave room for air
  and do not put it in a case or a bag.

## Install

1. On your PC, open the game's folder (Steam: right-click the game, Manage, Browse local files).
2. Copy these to a new folder on the device or an SD card, for example `Download/FFX`:
   - `FFX.exe`
   - `msvcr110.dll`, `msvcp110.dll`, `fmodex.dll`, `fmod_event.dll`, `iggy_w32.dll`
   - `data/FFX_Data.vbf` (in a folder named `data`)
   - `magicFiles/FFX` (the folder, inside one named `magicFiles`)

   For FFX-2 instead: `FFX-2.exe`, the same five DLLs, `data/FFX2_Data.vbf` and `magicFiles/FFX-2`.
3. Install the APK and open **FFX/X-2 (builds on device)**.
4. Press **FINAL FANTASY X**, then **Choose the folder**, and pick the folder from step 2. Android does
   not allow the Download folder itself, only a folder inside it.
   Then pick one:
   - **Play from here**: the big file is read where it is and only the small ones are copied. Keep the folder, and never take the card
     or drive out while you play: Android then closes the game, and what you did since your last save is lost. SD cards and USB drives
     have had little testing.
   - **Copy into the app**: everything is copied.
5. When that is done, press **FINAL FANTASY X** again and **Build**. You can turn the screen
   off. If the build is stopped, it goes on where it was the next time.
6. Press **FINAL FANTASY X** to play. If you chose **Copy into the app**, the folder from step 2 can now be deleted.

An update installs over the old version and keeps your saves; the app then puts the game together
again, mostly in under a minute. **Uninstalling deletes your saves.** From v0.1.2 on, the app looks for a new version when it opens
(Options, System). It downloads only after your yes.

Saves from a PC: **Options > System > Add saves**. Each becomes one more save and nothing is replaced.

Your saves are in `Android/data/com.ffxthor.game.ondevice/files/User/Documents/Square Enix/FINAL FANTASY X&X-2 HD Remaster`, in a folder
for each game.

## Controls

The controller works as on PC. Extra: Select+X turns Turbo on or off, and holding R2 fast-forwards.
In FFX, Select+R2 skips a scene; any button stops it.
The device's Back key asks before quitting: save in the game first.

## Known problems

- Character models can disappear for a moment in some scenes.
- The first minutes can stutter while the graphics are prepared for the first time.
- When the device overheats, it slows itself down for a few minutes and the game with it. FFX-2's Calm Lands camp does
  this on the Thor after 7 to 9 minutes. Let it cool, and give it air.
- Achievements sent to Steam: an early version unlocked the wrong one. That is fixed but not yet confirmed with a real
  send. **Send to Steam** is off unless you turn it on.

## Reporting a problem

Say what you were doing, where in the game, whether your copy is from Steam or GOG, and which device
you have. Attach these files from `Android/data/com.ffxthor.game.ondevice/files`:

- `ffx.log`, from the last time the game ran (copy it before you start the game again)
- `ffxbuild.log` (or `ffx2build.log` for FFX-2), if the build failed

Please do not post game files, or the app's own folder: they hold parts of the game.

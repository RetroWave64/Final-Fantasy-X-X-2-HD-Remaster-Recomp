# Ideas for later

Apart from the planned part, these are things that may come, in no fixed order. **They are not promised**, and nothing here
is in the app unless it says so.
Suggestions are welcome in the [issues](https://github.com/RetroWave64/Final-Fantasy-X-X-2-HD-Remaster-Recomp/issues).

## Planned

- **Finishing FFX-2's story tracker**: written steps for Chapters 2 to 5, and what each Episode Complete needs. Today only
  Chapter 1 has written steps; the other chapters show how many scenes you have seen.
- **The bottom screen follows your aim in FFX**: when you choose a target in battle, it shows that enemy without a tap. In
  v0.1.2, together with hiding the battle info on the top screen and a random battle setting. [Notes](ffx-battle-options.md)
- **FFX's mini-map on the bottom screen**, drawn large, close up or the whole area. In v0.1.2. [Notes](ffx-map.md)
- **Mod support**, for mods that replace game files, such as character models and textures. The aim is to use the same files
  as on PC, from a `mods` folder beside your own copy of the game. PC mods that change the game's program can't run here.
  In v0.2.0: replaced files load in both games, each mod has its own switch, and the PS2 characters' faces are done by the
  app; other mods that need a DLL are incomplete. [Notes](mods.md)

## Being looked at

- **Mods inside the app**: adding a downloaded zip, and a screen for the PS2 characters, are in v0.2.0. A larger list, or
  the download button on Nexus Mods, may come later; the button needs their approval for a public app. [Notes](mods.md)
- **60 fps, as an option.** 30 fps stays the normal mode. 60 only comes once it holds up over long play without touching
  the game's timing. Measured in FFX: drawing at 60 fits on the Thor, with almost no room left in heavy
  places. The smooth movement itself is not written. [Notes](60fps.md)
- **Playing from the folder you pick**, on internal storage, an SD card or a USB drive, so the app needs no second copy.
  Copying stays. In v0.1.2, with little testing on real cards
  and drives: one player has started the game that way. [Notes](external-files.md)
- **Downloading your own copy from Steam inside the app**, one game at a time, so no PC is needed. Copying files by hand
  stays. Nothing built yet. [Plan](steam-download.md)
- **RetroAchievements.** Waiting on whether they would accept the remaster. [Notes](retroachievements.md)

## Final Fantasy X

- **New Game+**: keep your abilities, gear and collectibles, and rebuild your stats. Perhaps with three modes, one of them
  with stronger enemies. [Design notes](feasibility.md#planned-new-game-for-ffx-after-the-picture-works)
- A true skip for in-game scenes, where holding R2 speeds them up today
  Project Spira's way is worth trying: run the whole scene at full speed behind a black screen. See "From Project Spira" below.
- A fiend page: fiends by area, with what they drop and how to overkill them
- A page for reaching 100% without an outside guide
- **Warnings before you miss something for good**: items you can lose and points of no return, worded without spoilers.
  Also for things that get locked behind a superboss, such as FFX's Dark Aeons (suggested on Reddit)
- **Treasure chests**: which ones you have and which are left. Marked on the Map page in v0.1.2; a list of every area is an idea for later.
  [Notes](chests.md) (The Al Bhed Primers page is in v0.1.2.)
- **More about each enemy**: resistance to status effects, and what a bribe costs. In v0.1.2.
  [Notes](ffx-battle-options.md)

## Final Fantasy X-2

- **Last Mission**, if people want it. It is not in the app today. It is part of `FFX-2.exe` and has its own start setting;
  running it has not been tried
- A special dressphere tracker, and where to find each dressphere
- A Blue Bullet tracker and an Alchemist Mix calculator
- A turn-based battle mode as a choice next to the original ATB. Looks possible; nothing built
- Presets for equipment and dresspheres
- Turbo

## The app

- The same page layout in both games
- Using the bottom screen with the controller

## From Project Spira (read 27 December 2026)

[Project Spira](https://github.com/Darmasus/Project-Spira) is FFX for the PS2 (USA) on a Windows PC, also by static recompilation. It is GPL-3.0, so we
copy none of its code; what follows is what its notes say, in our words. Its addresses are the PS2 game's and don't fit the remaster. Nothing here has
been tried in our app.

- **Skipping scenes.** It plays every step of a scene at 12 to 13 times normal speed behind a black screen, so story flags are still set. Two scenes took
  2.4 and 5.6 seconds. Ending the scene's timed waits early was faster, but once hung on a white screen, so the waits must stay.
- **Cutscene models everywhere.** It loads the detailed cutscene models in place of the ones used in the field. Whether the remaster's files allow the same,
  and what that costs on the Thor, is not known.
- **60 fps.** It moves the drawn shapes halfway between two pictures and leaves the game's logic at 30. The Thor's heavier scenes have little room for that ([60fps.md](60fps.md)).
- **Script names.** One script function that turns a character's lip movement on and off is named (507E). Could help with the PS2 faces' mouths.
- **Options.** Always-full Overdrive, HP and MP always full, and more Gil, as switches.

## From OpenFayth 1.3.9 (read 1 January 2027)

[OpenFayth](https://github.com/mugigi/OpenFayth) is FFX from the European PS2 disc with its own engine. GPL-3.0: ideas only, in our words, no code. Importing
saves, skipping scenes and vibration came to our app in 0.3.0, the rest has not been tried. Its own notes say nobody has checked that game from beginning to end.

- **Import a save**, from a file, inside the app. It reads PCSX2 memory cards and Steam, Switch, PS3 and Vita saves. Ours would start with the remaster's own saves.
- **Skipping scenes** behind a black screen until you have control again, as in Project Spira: two projects now do it that way.
- **Music at its normal speed** while the game is sped up.
- **Text speed**, leaving voiced lines at their own pace.
- **Holding Select opens the settings** anywhere, also in battle. A model for an in-game page.
- **Vibration.** We left it out, as it needs its own code on Android.
- **Smoother motion** as in-between pictures: the game's steps stay as they are, one late picture no longer turns it off, and a few effects still do.
- **Saying why a copy is refused** before building, such as an incomplete disc image.

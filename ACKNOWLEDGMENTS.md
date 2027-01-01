# Acknowledgments

This port stands on other people's work. Thank you to:

## Research and tools

- **[FFXDataParser](https://github.com/Karifean/FFXDataParser)** by Karifean (MIT License): the
  community's reader for FFX's data and its event scripts (ATEL). Its names for the script
  functions and save-data fields made it possible to find the game's tutorials and build the
  tutorial-skip option. Used as a research tool only; none of its code is in the app.
- **[FFX Cutscene Skip & Turbo](https://github.com/wwwroot/FFX-Cutscene-Skip-Turbo)** by
  wwwroot (MIT License; [Nexus Mods](https://www.nexusmods.com/finalfantasyxx2hdremaster/mods/353)):
  Turbo, the dialogue fast-forward and the intro skip follow its findings (the game's time step,
  dialogue advance, opening-logo flag, and battle and movie state), reimplemented here for the
  recompiled game. It credits Kaldaien's UnX for the original speed research.
- **[UnX](https://github.com/Kaldaien/UnX)** by Kaldaien (MIT License): where FFX keeps who took part in a fight and who
  earns AP, used for the Shared AP option. Its notes on FFX-2's loading helped too. So did its list of FFX-2's test switches (`docs/cheats.md`). No code taken.
- **[ffx-rust](https://github.com/yutamago/ffx-rust)** by yutamago (MIT or Apache-2.0): names of FFX's values for the target
  cursor, the battle display, random battles, the mini-map and the test switches the cheats use, and how event scripts and treasures are stored. The 60 fps test's way of showing
  effects again between game steps (`runtime/host/ffx_effects.c`) is adapted from its fps-unlock mod, under the MIT License.
- **[Fahrenheit](https://github.com/fahrenheit-crew/fahrenheit)** and the FFX modding and
  speedrunning community, whose published research on the HD Remaster pointed the way.

## Mods the app links to

- **Restore PS2 Tidus, Yuna, Auron, Wakka, Lulu, Rikku and Seymour "but Fully Refined"** by
  [vyacharin](https://www.nexusmods.com/profile/vyacharin/mods?gameId=1515) on Nexus Mods. The app has none of these mods and
  does not change them: players download them from the author's pages. The author thanks **ffgriever** (External File Loader), the
  **Fahrenheit team** (research into the game's code), **Impulserina** (the pioneer of bringing the PS2 look back to the
  Remaster) and Tsuda Kageyu (MinHook); the original models and textures are Square Enix's.

## Libraries in the app

- **[libvpx](https://chromium.googlesource.com/webm/libvpx)** by the WebM Project authors (BSD
  License): decodes the game's movies natively.
- **[SDL2](https://www.libsdl.org/)** by Sam Lantinga and contributors (zlib License): window,
  input and audio.
- **[JavaSteam](https://github.com/Longi94/JavaSteam)** by Long Tran (MIT License): speaks to Steam
  for the optional sign-in and achievements, with Bouncy Castle, Protocol Buffers, Ktor, OkHttp
  and the Kotlin libraries it needs. [ZXing](https://github.com/zxing/zxing) (Apache License 2.0)
  makes the sign-in code. The idea of a QR sign-in came from
  [ff7-recomp-android](https://github.com/bhuiyah/ff7-recomp-android); none of its code is used.
- **[pcrecomp](https://github.com/sp00nznet/pcrecomp)** by sp00nz (MIT License): the converter
  this port began with, and part of its runtime.
- **LLVM, Capstone, Python** and other packages built by the
  [Termux](https://github.com/termux/termux-packages) project: they build the game on the device.
- **[stb_truetype](https://github.com/nothings/stb)** by Sean Barrett (public domain / MIT).

Final Fantasy X/X-2 HD Remaster is © Square Enix. This project contains no game data or code;
it runs only with your own copy of the game.

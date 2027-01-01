# Steam and GOG: what differs, and how one project supports both

Analysis 2026-12-23. Built 2026-12-24: the release list, the version check, the PC build tools,
and the runtime and app part (sections 1 to 4 below).

Compared: the user's own GOG install (GOG build 60167371735553975) and own Steam install
(app 359870, build 25501027, depot 359871 manifest 1235377778411650212, state "fully installed").
Everything below was measured on those two copies. Older builds from either store were not
available and are **not** covered.

## Result

Both stores ship the same game revision. The executables were linked in the same build (same PE
timestamps, 2026-09-10) and every function and global is at the same address. In each game exe
the code differs in one 23-byte spot.

| Item | GOG and Steam |
|---|---|
| `FFX.exe`, `FFX-2.exe`, `FFX&X-2_Will.exe`: `.rdata`, `.data`, `.rodata`, `_RDATA`, `.reloc` | Identical bytes |
| Same three exes: `.text` | Identical except 23 bytes in one function (below) |
| Same three exes: `.rsrc` | One resource differs: the application manifest (type 24). The rest are the same, moved along |
| Same three exes: Authenticode signature | Steam: 12,032 bytes after the last section. GOG: the header still points at it, the data is gone |
| Imports (names, order, table addresses) | Identical, including the 9 from `steam_api.dll` |
| `FFX&X-2_LAUNCHER.exe` (not used by the port) | Same `.text`; manifest and signature differ |
| `msvcr110`, `msvcp110`, `fmodex`, `fmod_event`, `iggy_w32` DLLs | Identical files |
| `magicFiles/` (581 FFX, 844 FFX-2) | Identical files, all 1,425 by SHA-256 |
| `data/metamenu.vbf` | Identical file |
| `data/FFX_Data.vbf`, `data/FFX2_Data.vbf` | Identical files, compared byte for byte (20,701,622,962 and 17,867,755,892 bytes) |
| `steam_api.dll` (not used by the port) | Different: Valve's on Steam, a wrapper over Galaxy on GOG |
| Only in GOG (not used by the port) | `Galaxy.dll`, `GalaxyConfig.json`, `dinput8.dll`, `xinput9_1_0.dll`, `goginput.ini`, installer files |

### The 23 bytes

| Exe | Address | Steam | GOG |
|---|---|---|---|
| `FFX.exe` | `0x62528E` | `ShellExecuteW(0, 0, "...\FFX&X-2_LAUNCHER.exe", 0, 0, SW_SHOWNORMAL)` | 23 `nop`s |
| `FFX-2.exe` | `0xAB4BBE` | the same | 23 `nop`s |
| `FFX&X-2_Will.exe` | `0x6251DE` | the same instructions (call target not looked up by name) | 23 `nop`s |

It is in the window procedure, after `DestroyWindow`: closing the game window opens the launcher
again on Steam. On Android there is no launcher, and `runtime/host/ffx_shell.c` already answers
`ShellExecuteW` by opening nothing, so both behave the same.

### Protection

Neither game exe is packed or encrypted: the entry points, sections and imports are the same plain
ones. Both call the ordinary Steamworks start-up functions, which `runtime/host/ffx_steam.c`
already answers. Nothing has to be removed or bypassed for the Steam copy.

### Conversion test

Both Steam exes were converted to C in a throwaway folder (`build/analysis/`) with the same
pcrecomp, seeds and hook wrappers as the GOG ones, and compared with `gen/`:
the only game code that differs is the launcher call above (one function per game: `recomp_0025.c`
for FFX, `recomp_0066.c` for FFX-2). Function lists match apart from that function's instruction
counts, and the import stubs are identical. Two differences came from our own tools: one file's line
endings, and the order in which `lift.py` adds hook wrappers (it walks a set, so the order changes
from run to run). `lift.py` now sorts them. Repeated on 2026-12-24 with the converter of patch 0020:
Steam and GOG again differ only in that call, in both games.

## What in the project is tied to one release

| Where | Before | Now |
|---|---|---|
| `tools/lift.py`, `lift_magic.py`, `seeds.py` | GOG's exe hash or folder written in | Any listed release, found and checked by `tools/release.py` |
| Seeds, `HOOKS`, `x87local.py`'s list | One set, no name | Filed under their code revision; refused for any other |
| `tools/push_game.sh` | GOG folder; size check only; stopped if there was no `User/` folder (made by this project's own runs, neither store ships it) | Any listed release; small files compared by hash; `User/` copied only if there, else a one-line English settings file |
| The app (`Games.java`, `StartActivity.java`) | Only checked that files exist; said "GOG"; left a first start to the game's Japanese settings | `GameFiles.java` checks the files; names the store found; writes the first settings in the device's language |
| Runtime features (`ffx_hud`, `ffx_continue`, `ffx_turbo`, `ffx_tutorial`, `ffx_fastmath`, `ffx_x87local`, `ffx_magicfix`) | Addresses written into each file; each compared about 7 bytes before turning on | Named in `runtime/host/addr/<revision>.h`; the exe's hash is checked once at start |

The addresses are correct for both of today's releases, because the two layouts are the same. That is a
measured fact about these two files, not a rule: a future patch would move them.

## Approach: separate the store from the code revision

A **code revision** is what the converted code and all addresses belong to. A **release** is a
store's packaging of a code revision. Today there are two releases of one revision:

    gog-60167371735553975 --+
                            +--> code revision 2026-09-10 --> one set of converted code,
    steam-25501027 ---------+                                addresses, hooks, seeds, one APK

So there is one build, with no second copy of generated code and no per-store `#ifdef`.

### 1. Release list (`tools/releases/`, data only)

`<revision>.revision.json`: per exe its link timestamp, a hash of every section the converted code
depends on, and the allowed differences (address, size, a hash of the bytes in each release); then
size and SHA-256 of the 1,432 files the releases share. `<store>-<build>.json`: the store, build,
revision, and size and SHA-256 of its three exes. Hashes, sizes and addresses only; no game content.
Both are written by `tools/release.py record` from known good copies, never by hand.

### 2. Detect and validate (`tools/release.py`)

    python tools/release.py check [folder|steam|gog] [--game ffx|ffx2|will|both] [--full]

Without a folder it looks in Steam's library list and GOG's registry entry (or `GAME_DIR`), and uses the
first good copy, saying which. A store asked for by name is never swapped for the other.

| Result | When |
|---|---|
| Supported | Names the store, build and code revision |
| Missing | Lists the files, and how to repair the install |
| Incomplete | Blank parts or a cut-short file: Steam reserves full-size blank files while it downloads |
| Changed | A file is not the original (mods, damage) |
| Mixed | The two games' exes come from different releases |
| Same code, new packaging | An unlisted exe whose code matches a known revision: `record` can add it |
| Different version | An exe of another build, with its timestamp and hash |

Every small file is hashed. The two big archives are checked by size, header (it lists every file
inside with an MD5) and 64 samples for blank parts; a change inside a packed file that leaves the
header alone is only found by `--full`. `tools/release_test.py` breaks copies in each of these ways.

### 3. Build pipeline

The same commands as before; each finds and checks the copy itself:

    python tools/lift.py ffx [steam|gog|folder]        then ffx2, dlls
    python tools/lift_magic.py ffx [copy]              then ffx2
    python tools/x87local.py ffx
    tools/compile_check.py, tools/build_android.py     as before
    tools/push_game.sh both [copy]

`gen/<game>/release.json` says which release the code came from. Changing store converts no spell
DLL again. `GEN_DIR=<folder>` converts somewhere else, to compare two copies.

### 4. Runtime and app

- `runtime/host/addr/<revision>.h` names every address the features use. The converted code in the
  library is of one revision, so the header is chosen when compiling, from `gen/<game>/release.json`.
  A name a revision lacks stops the build at the feature that needs it.
- `ffx_release.c`: at start the exe in the game folder is hashed and must be a release of the revision the
  library was built from. If not, nothing of it is loaded and `ffx.log` says what it is and what is supported.
- `tools/release.py tables` (run by the build) turns the list into `build/tables/ffx_releases.h` and the
  app's `releases.txt` asset. Hashes and sizes only.
- `GameFiles.java` makes the same checks as `release.py` for the start screen, off its thread. Files that passed
  are not read again until a size, a time or the list changes. One difference: an archive with a
  changed file list (mods) can still be played, with a note. Exes, DLLs and spell files must be original,
  because the converted code was made from them.
- `ffx_steam.c` stays as it was: both exes import the same 9 functions.
- Tests: `tools/release_test.py` (PC tool), `tools/app_files_test.sh` (the app's check, run on the PC),
  `tools/app_folder_test.sh` (finding the games in the chosen folder, on the PC).

### 5. Adding a release later

- Same code, new packaging: `tools/release.py record <revision>` with a copy of every release of that
  revision, the new one included.
- New code: `record` under a new revision name. Seeds, hooks and addresses have to be found again
  for it (matching functions by their code gives candidates; each is confirmed by a test). Until they
  are filed under its name, `lift.py` refuses it. The addresses go in `runtime/host/addr/<revision>.h`.

## Files and distribution

No game files, generated code, or built APKs with converted code are committed or shared. That holds
for both stores. Each user builds from their own copy. Signing in to Steam from the app was
considered: it would still need the full download, would not supply the converted code, and relies on
unofficial access, so the store's own client does the downloading.

## Test plan (both releases, separately)

1. Validator: each real copy; plus a missing file, one changed byte, a blank file, mixed copies and an unknown exe.
2. Converter: output from each copy is equivalent, as in the test above.
3. On the Thor, once with only GOG files and once with only Steam files: both games start, new game,
   save, load, battle with spells, a movie, sound and voices, bottom screen, Continue, Turbo.
4. First start with no `User` folder.
5. A save made with one release loaded with the other.

## Run on Windows, 2026-12-24

The Windows test build (converted from the GOG exes, 2026-12-14) ran both games for about a minute from a folder
holding only Steam files, and again from one holding only GOG files: no crash, both reach their title
or opening scene at about 30 fps, all 581 FFX spell DLLs load from the Steam copy. One build, both stores' files.
Not covered: input, saves, battles, sound checked by ear.

With no `GameSetting.ini` the game writes one itself, with **`Language=jp`**. Given a file holding only
`Language=en` it keeps that and fills in the rest, so `push_game.sh` now writes that line on a first
copy (`FFX_LANGUAGE` for another language). The app does the same for files copied by hand.

## Not known yet

- Nothing has been run with the Steam files on the Thor.
- Where Steam's PC version keeps its saves, and whether importing PC saves needs any change.
- Older Steam or GOG builds. Their addresses should be assumed different.

## Thor results, 2026-12-24

The same app, on the GOG files and then with Steam's two exes in their place (every other file is identical in both):

| | GOG files | Steam files |
|---|---|---|
| Start screen names the store | yes | yes |
| FFX, 26 s from start | runs, all features on | same, same frame statistics |
| FFX-2, 26 s from start | runs | same, same frame statistics |

- An exe cut short is refused by the start screen, and by the library when started past it.
- `tools/push_game.sh both steam`, then `gog`: only the two exes were sent; saves and settings unchanged.
- The first settings file the app writes was given to the game on the PC: English kept, the rest filled in.
- Saves made with the GOG exe load with Steam's (Continue, twice), and battles run.
- A manual save was written on Steam's files (2026-12-24 08:31); play and sound were fine.
- FFX-2 on Steam's files: it works (2026-12-24); the log read then held 17 s, no errors.
- Not tested: loading that FFX save again, an FFX-2 save, and a first start on the Thor with no `User` folder.

Turbo did nothing in Kilika's woods. Not a store difference: the game's own list (0x81FD30) allows one step
a frame at some story moments. Turbo now passes it by, as the game's own booster does (hook 0081FD30).
Steps counted at 0x12FB7F0, same place, scene 0x1B84: 1.00x before, 2.00x after, at 30 fps.

Signing in and achievements: docs/steam.md.

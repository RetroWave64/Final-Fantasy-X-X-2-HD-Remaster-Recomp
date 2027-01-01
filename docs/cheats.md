# Cheats and difficulty

How the Cheats page works, and what is known about it. Code: `runtime/host/ffx_cheats.c`, `Cheats.java`,
the pages in `BattlePanel.java` (FFX) and `X2Screens.java` (FFX-2), the options in `StartActivity.java`.

Both games still hold the makers' own test switches: one byte each, read by the battle code. Most cheats only
set such a byte, at every picture, because a battle's start clears some of them. Nothing has to be built again
on the device for this: no game code is changed.

| Cheat | FFX | FFX-2 |
|---|---|---|
| No damage (party) | `0x112A8F9` | `0xDF68B8` |
| Free MP | `0x112A901` | `0xDF68C5` |
| Always critical | `0x112A90D` | `0xDF68CC` |
| Rare steals and drops | `0x112A911` | `0xDF68D5` |
| Overdrive ready | each record's `+0x5BC` set to `+0x5BD` | none |
| AP, gil (and EXP in FFX-2) | the enemy's rewards, `+0xF88` -> gil, AP, AP for an overkill | record `+0x69C` EXP, `+0x6A0` AP, `+0x6A4` gil |
| Difficulty | HP `+0x594`, `+0x5D0`; strength `+0x5A8`; magic `+0x5AA` | `+0x384`, `+0x3B4`; `+0x396`; `+0x398` |

The games' own switches for AP and gil only know "100 times", so the rewards themselves are changed instead,
once for each enemy when it first shows up.

Difficulty: HP 0.7, 1.5 or 2.5 times for Easy, Hard and Very hard. Damage grows with about the cube of
strength, so strength and magic get the cube root of 0.6, 1.4 or 2.0. Defense stays.

UnX (Kaldaien) lists FFX-2's table 0x1000 higher than it is in the Steam FFX-2.exe of today. With that taken
off, each one above was found in the code that reads it. Only those facts were used, no code.

Skipping a scene (`ffx_turbo.c`): bit 1 of the script's control block (`*0x1326B28`) says whether the player can
walk; a message window that asks something has bit 1 of `+0x1D`.

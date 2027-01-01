# Performance on the Ayn Thor

Measured on the Thor (Snapdragon 8 Gen 2, Adreno 740) in FFX's field, the same area each time,
with `FFX_STATS=1` in ffx.env and `build/perf/capture.sh <label> 20` (20 s of simpleperf at
2 kHz over the whole app, temperatures, clocks). Scenes differ a little between runs; compare
like with like.

## Reading the numbers

`FFX_STATS=1` prints three lines a second to ffx.log:

- `[pace]`: the intervals between presents: median, p95, p99, max; "late" over 50 ms (a frame
  shown twice at 30 fps on a 60 Hz screen), "early" under 25 ms.
- `[gpu]`: the GPU's own time a frame (Vulkan timestamps), the render thread's waits on a frame
  slot and on the swapchain, and pipelines and shaders made that second with their cost.
- `[stats]`: render passes a frame and why any ended early, draws, objects, pipelines, uploads.

simpleperf by thread name misleads: every guest thread is named `Thread-3`. Sort by `tid`.

## Where the time went

The game is CPU-bound, not GPU-bound: the GPU spends 2-3 ms on a 33 ms frame (10-17% busy at
its lowest clock). Every guest thread runs one at a time under the machine lock (host_lite.c),
so the game's threads' work adds up serially, and taking work off any of them shortens the frame.

| Run | fps (median frame) | samples / 20 s | notes |
|---|---|---|---|
| Baseline | 27-28 (37 ms) | 49,452 | kernel 9.4%, two matrix routines 37% of the main thread's game code |
| + fastmath | 30 (33 ms) | 47,395 | main thread 24% less CPU a frame |
| + per-object wait channels | 30 (33 ms) | 30,863 | 35% less CPU in all; each worker 6.2% to 3.4% |
| + x87local (12 routines) | 30 (33 ms) | 35,443 * | those routines ~12% of samples to ~4% |

\* a heavier scene (GPU 17% busy against 10%); the routines' own share is the comparison.

X-2 (no game-specific changes, the shared fixes only): 30 fps in its field, median 33.5 ms, no
late frames, 23,977 samples; movies 30 fps with the GPU at 0.3 ms.

## What changed

- **fastmath** (runtime/host/ffx_fastmath.c): FFX's two vector-times-matrix routines, built by
  the game without optimisation, done natively with the game's exact rounding order. Hooked through
  tools/lift.py HOOKS. `FFX_FASTMATH=verify` ran 2 million calls against the game's code: no
  difference.
- **Per-object wait channels** (patches/pcrecomp-0016): every SetEvent, ReleaseMutex and
  ReleaseSemaphore used to wake every waiting thread through one channel (a thundering herd: 12%
  of the CPU in the kernel's futex and scheduler). Waits on one object now sleep on one of 64
  channels chosen by its handle; a signal wakes only that channel's waiters (and the
  multi-object waiters' shared one). A signal also counts the change before reading the waiter
  count, so it cannot be missed.
- **x87local** (tools/x87local.py, runtime/host/ffx_x87local.c): copies of 12 hot leaf float
  routines compiled with pcrecomp's RECOMP_X87_LOCAL, which keeps the x87 stack in host
  registers. The game is built without it since a battle crash with it on (2026-12-13); a leaf
  routine calls nothing and hands its values back to the ring at every return, so the copies are
  safe where the game-wide switch was not. The generator traces every store to the pointer it goes
  through; `FFX_X87LOCAL=verify` compares registers, the x87 stack, the stack around the call and
  every byte written: 7 million calls, no difference. The generated file (gen/ffx/x87local.inc) is
  game-derived and never committed.
- **Pipeline cache on disk** (d3d11_draw.c): `vk_pipelines_<exe>.bin` in the game folder, checked
  against the GPU and driver's header before use, written from its own thread through a temporary
  file a few seconds after the last new pipeline. New pipelines cost 5-15 ms each and made the
  late frames (63-88 ms) on entering an area; a second visit now loads them.
- **Timer overflow** (vk.c now_ns): the counter times 1e9 wrapped 2^64 every ~18 s of uptime, which
  put a bogus interval in the stats and briefly threw off the FPS readout.
- **Render pass attribution** (d3d11_draw.c, d3d11_context.c, vk.c): a new target or a frame end
  was counted as a pass "ended early"; the real number is 0-1 a frame, not 13.
- **Bottom panel** (BattlePanel.java): its backdrop, pyrefly glows and window fills reuse
  gradient shaders placed by a matrix instead of making 20-30 new ones each redraw. The windows
  are recorded into a RenderNode kept as a GPU layer and recorded again only when the game's data
  changes, a tap, an easing or fade, or once a second; what always moves (overdrive pulses, the
  enemy pointer, a weakness's glow, damage numbers) is drawn live over it. In a battle, from
  `dumpsys gfxinfo <pkg> framestats`: the render thread's draw commands 1.84 to 0.99 ms a panel
  frame, the whole frame 4.6 to 3.5 ms. What is left is mostly Android's and the GL driver's
  fixed cost a frame (about 3.5 ms of render-thread CPU in all, ~7% of a core at the panel's ~20
  frames a second: a 33 ms timer on a 60 Hz screen lands on every third refresh). Fewer panel
  frames would be the only further cut, at the cost of smoother pulses and pyreflies.

Battle (Ragora and two Killer Bees, after all of the above): 30 fps, median 33.3 ms, p95 38-41 ms,
GPU 3.3-3.4 ms a frame, 327 draws, 19 passes. The CPU clocks had dropped (big core 1.84 GHz) at
81-84 C with the Thor on its charger at 100%, and the frame rate held.

## Checked and left alone

- Render passes: 19-24 a frame, 0-1 ended early. Draws 170-800 a frame through one descriptor and
  ring path; the GPU is idle most of the frame, so merging passes or clears would gain nothing
  measurable.
- Shaders and pipelines: none made in steady play; the disk cache covers the first visit's cost.
- The swapchain image is cleared before each present's blit even without letterboxing: one cheap
  clear on a GPU that is 85% idle.

## Still open

- A long-session heat test, and a battle baseline (battles draw more).
- More hot game routines: 0x71F320 (worker threads, large, with calls), 0x83DE10, 0x4F6FC0,
  0x4CA360 (one call). Each wants either x87local with calls allowed or the game-wide switch once
  the 2026-12-13 crash is understood.
- The render thread's own game code (0x59A650, 0x598B50) and `ffx_obj_addref`/`ffx_obj_of` on
  every draw.

## A whole session (2026-12-19)

The results above are 20-second samples. A 762-second session on the same build, with the x87local
copies off, did not hold 30 fps: about 25.7 fps (median) for most of it, 16 to 22 near the end. The GPU
took 2.4 to 3.5 ms a frame, so the time is on the CPU. The cause is not known yet: it needs a profile
taken while it is slow.

## The 19 x87local routines on (2026-12-22)

Checked against the game's code first: 249 million calls, none differed. Then 20 s of play, saved in
build/perf/native19: 30 fps (median about 33.4 ms), GPU 2.3 ms, 153 draws, 20,109 samples. The scene is
lighter than the earlier ones (about 200 to 330 draws), so the sample counts are not a before and after.

The hottest CPU sensor read 66 to 87 C in that run, and 94.7 C a few minutes before it. The big core
moved between 3.19 and 1.84 GHz, which looks like heat limiting; the other cores stayed at full clock.
That may explain the slow session of 2026-12-19, but it logged no temperatures, so it is not shown.

The hottest single routine is now 0x00598B50, on the render thread (2.3%); a native one is being built.

## The slow stretches: threads on the slow cores (2026-12-22)

Profiled while slow (build/perf/slow1: 19 fps, 330 to 370 draws, GPU 3.8 ms). Heat held the prime core at
1.84 GHz, and the game's four worker threads and FMOD's thread were running on CPUs 0-2, the 2.0 GHz
cores: only the main and render threads were kept off those. All of them take turns on one lock, so a
worker on a slow core holds up the whole frame.

Moved live with taskset, 11 s each, same scene and draws, prime core at 1.84 GHz throughout:

| Workers and FMOD on | First | Second |
|---|---|---|
| any core (as before) | 22.8 fps | 23.1 fps |
| CPUs 3-7 | 30.0 fps | 30.0 fps |

ffx_perf.c now sets this on the game's first thread, and every thread it starts inherits it. Not yet
measured: power draw and heat over a long session with the workers on the faster cores.

Installed 2026-12-22 23:05 and checked in the field: every game and sound thread is kept to CPUs 3-7, and
20 s ran at 30 fps (median 33.2 to 33.9 ms, p95 under 37 ms, 226 draws) with the prime core at 1.84 GHz and
the fastmath checks on. The native 0x00598B50 matched the game's code in all of its first 2 million calls.

Fifteen more minutes of the same run (build/perf/heat_1222.txt, checks still on, on AC power): after
the first minute no second fell below 29.7 fps. The prime core read 1.84 GHz in all 30 samples and the
hottest core 82 to 84 C. The battery went from 41 to 46 C and the board sensor levelled off near 77.5 C.
By the end the checks had covered 202 million fastmath calls and 46 million slot clears, none differing.
Still to do: the same with the checks off, moving through heavier areas, and from a cold start.

## Heat: what the port tells Android (2026-12-22)

After the run above the CPU cores read 86 to 89 C and the battery 46 C (build/perf/heat1). The checks still
on were about 12% of the CPU cycles; they go off at the next start. Cores 3-6 stayed at 2.7 to 2.8 GHz
although the frame rate was capped with time to spare. The performance hint session was given the time from
frame to frame, wait included, which at 30 fps always equals its 33.3 ms target, so it never called for
lower clocks. It is now given the time the game's threads held the machine lock, against 25 ms. Built, not
measured yet: whether the clocks and the temperature come down, and that heavy scenes keep 30 fps.

### Result: no effect on heat (2026-12-22/23)

build/perf/ab_heat.sh played the opening scene from the start, old report then new, about 5 minutes each,
after a pause (battery 47 and 46 C at the start). Two of four planned rounds were run, as they matched:
board sensor 68.9 to 72.4 C with the old, 68.8 to 72.3 C with the new; battery 46 C in both; cores 3-6 at
2.71 GHz and the prime core at 1.84 GHz in every sample of both. The explanation above was wrong. With the
game closed and cores 3-7 idle the same clocks are read, so they are not set by what the game asks for.
The battery stayed at 46 C through 8 minutes with the game closed. The work figure is still useful: 6 to
26 ms of each 33 ms frame in that scene.

## How the library is built (2026-12-23)

Left closed overnight the Thor read 35 C at the battery and 40 C at the board with its clocks still at 2.7
and 1.84 GHz, so the clocks alone do not make the heat: the work does. The opening scene is the
repeatable test (build/perf/icache/run.sh: counters over 14 s from second 45, no input). Two runs before
any change: 23.0 and 22.5 billion user cycles, 40.4 and 39.8 billion instructions, 26% and 25% of cycles
stalled for instructions, 67 and 63 million L1 instruction TLB refills. (18.5 and 18.3 billion cycles in the
14 s after that.)

Causes, all in the build rather than the game's code:

- **Default symbol visibility.** In a shared library that sends each use of a register global through the
  address table and each of 47,706 called functions through a stub. Now hidden, with the registers, returned flags
  and g_cur_func in one 64-byte block (patch 0018, RECOMP_REG_FILE; REG_FILE=0 for the old way). libffx.so
  went from 889 to 557 MB, libffx2.so from 743 to 522 MB.
- **The turn clock** was read at every import while a thread waited: 97% of shim_entry's 3.9% of the
  profile was that one instruction. Now every eighth import (patch 0019).
- **Hot functions scattered** over the code: tools/hot_order.py makes a list from profiles
  (build/android/order-<game>.txt) and the link puts them side by side. FFX only so far.

Measured on the Thor 2026-12-24, all runs within ten minutes of each other (billions, 14 s from second 45 | the
next 14 s; L1 instruction TLB refills in millions):

| Build | Runs | Cycles | Instructions | TLB refills |
|---|---|---|---|---|
| Old (2026-12-22) | 1 | 19.7, 15.9 | 40.4, 30.0 | 51 |
| New | 1 | 17.9, 14.6 | 32.6, 24.8 | 34 |
| New, hot functions grouped | 2 | 17.9 and 17.8, 14.5 and 14.6 | 32.8 and 32.4, 24.7 and 24.6 | 44, 43 |

So 17 to 19% fewer instructions and 8 to 9% fewer cycles. The old build read 23.0 and 22.5 the night before,
so cycles are only comparable within one session; instructions repeat within 1.5%. 30 fps before and after.
**Grouping gained nothing** (same cycles, more TLB refills): not used (the list is set aside as
build/android/off-order-ffx.txt). Both games start and draw correctly. Heat and longer play: not measured.

Compile with JOBS=5 at most for the
big files on a 16 GB PC; 16 at once ran out of memory.

### 11 minutes of play on the 2026-12-24 build (Steam files)

build/perf/steam_field1: Kilika's woods, some battles, then mostly standing in the field, on AC power,
2x Turbo on part of the time (without effect there: ffx_turbo.c). Every sample from 08:12 on read about 30 fps.
Hottest core 57.7 C on average in the first quarter and 58.9 C in the last, 63.3 C at most. The board sensor
rose from 46.0 to 49.4 C and was still rising slowly; the battery stayed at 24 to 25 C.
A 20 s profile in a battle: 28.4 G cycles. The run of 2026-12-22 read 82 to 84 C, but with checks on, a battery
that started at 41 C and an unknown fan setting, so the difference is not all the build's.

The same morning, 8 minutes into active play with 2x Turbo really running (two game steps a frame): hottest
core 60 to 76 C over 30 s, board 53.5 to 54.0 C, battery 26 C. Longer active play is still to be measured.

## A tester's report, 27 December 2026 (not reproduced here yet)

A Thor Pro, FFX; the app version was not said. Their words in short, not our measurements:

- 1080p with the highest settings: 30 fps in the opening, about 25 when Kimahri appears and while Tidus climbs the hill, and the same as the first
  battle starts. The breaking glass drops frames for a moment. 720p cures the hill only.
- It gets better each time the opening plays again. Pictures (pipelines) made for the first time and then kept would explain that; not checked.
- **With our bottom screen shown it falls to about 18 fps; with the Thor's own utility there instead it holds 30.** To look at first.
- The CPU reads 1.84 GHz throughout. Forcing CPU and GPU to full speed cures all of it, so there is too little room at the normal clocks. We don't ask
  players to force clocks.
- They suspect the graphics driver. The app uses the system's. Nothing here points to the driver so far.
- Overdrives, summons and magic show properly without slowdown. The game came up in Italian, with their save.

Likely cause, found the same day: at the highest settings the game also runs heavy shading (HDAO) and 8x MSAA, and the GPU has little room left
(22.8 ms a frame in Kilika, against 6.7 with a lighter 1080p mix). Not shown on their device. Figures: ffx-rust-review.md.

To do: the same scenes at 1080p and the highest settings, with and without the bottom screen, at normal clocks, more than one time through.

## First-time hitches, and what OpenFayth does (28 December 2026, nothing built)

[OpenFayth](https://github.com/mugigi/OpenFayth) is FFX from the PS2 disc (PAL) with a new graphics engine in Rust. GPL-3.0: ideas only, no code. Its engine and
addresses don't fit the remaster. Two ideas fit: it makes all its shaders before play starts, because one made in the middle of a fight makes the
picture jump on small machines; and it prepares characters that are still off the screen, one a frame.

We make each pipeline (how one kind of thing is drawn) the moment it is first needed, in the middle of a frame. From logs we already had, 19 to 27 December:

| Run | New pipelines | Time each | Worst second |
| --- | --- | --- | --- |
| build/perf/sync | 30 | 7.9 ms | 194 ms |
| build/perf/x2field (FFX-2) | 25 | 4.7 ms | 57 ms |
| stable_1219_1222.log | 189 | 1.3 ms | 97 ms |
| The other 18 logs with new ones | 1 to 170 | 0.2 to 0.6 ms | 14 ms or less |

- The likely reading: the first two rows had not met those pipelines before, the last row had them kept on disk. A frame has 33 ms, so several new ones in a
  row is a visible hitch, once. It fits the tester's opening getting better each time, but it was not checked on their device.
- It does **not** explain drops that stay: heavy GPU settings, the bottom screen report above, or the 60 fps test running out of room.
- Idea, untried: keep a list of the pipelines both games use (settings and shader fingerprints, no game code) and make them before play, behind the
  loading picture. To prove: that the list is the same on every device and setting, and how long it takes.
- Test: empty the kept file in the test app, play the opening, count late frames; the same with the list.

## Turnip on the Thor: stretched characters, and speed (31 December 2026, test app 56)

TurnipZ 0.5.0 on the Adreno 740. FFX, a save by a sphere on stone steps (save 2), 8 or 16 pictures over a short walk each time.
Without a setting, characters were stretched into a brown wall in roughly half the pictures; scenery was right.

| Turnip setting | Characters |
| --- | --- |
| none | broken |
| TU_DEBUG=sysmem; nobin; nocb; IR3_SHADER_DEBUG=nodescprefetch | broken (each by itself) |
| IR3_SHADER_DEBUG=nopreamble | broken in another way |
| TU_DEBUG=flushall; syncdraw | right, but flushall costs GPU time (8.2 ms a frame against 6.8 to 7.0) |
| IR3_SHADER_DEBUG=noearlypreamble | right, 6.8 ms |
| IR3_SHADER_DEBUG=nouboopt | right, 7.0 ms |

The app sets the last two for Turnip (`IR3_SHADER_DEBUG=nouboopt,noearlypreamble` in vk.c). They stop Turnip from loading a draw's
constants early. Why that goes wrong is not known: a fault in Turnip, or something our layer does that only Turnip minds.

Same spot, same app, each driver once, last seconds of a short run:

| | Thor's own driver | Turnip |
| --- | --- | --- |
| FFX standing, 60 fps test: GPU | 7.0 ms a frame | 6.9 to 7.0 ms |
| FFX: drawing thread's processor time | 8.9 to 9.6 ms a frame | 6.4 to 6.9 ms |
| FFX: slowest 5% of frames | 22.5 to 23.5 ms | 27.7 to 27.8 ms (less even) |
| FFX-2 Calm Lands camp after a walk | 25 fps, GPU 11.2 ms | 25 fps, GPU 10.8 ms |

So Turnip draws with about 30% less processor work in FFX, but frames came less evenly, and it made neither game faster here.
FFX-2's 25 fps in the camp is the processor's limit (41 ms of work a frame), not the driver's. Heat and long play: not measured.

## The foot of the Kilika steps is too heavy for the 60 fps test (1 January 2027, test app 59, Thor)

Save 2, standing still at the foot of the steps (Kimahri, Lulu, two fires), last 10 seconds, each once. Two 5 second samples a row.

| | Pictures a second | Game steps a second (30 wanted) | Drawing thread | GPU busy, at 401 MHz |
| --- | --- | --- | --- | --- |
| 60 fps test, Turnip | 42 | 21 | 11.5 ms a picture | 38% |
| 60 fps test, the Thor's own driver | 37 | 19 | 14.5 to 15.4 ms | 38% |
| 60 fps test off, own driver | 30 | 30 | not read | not read |
| Further up the steps, 60 fps test, own driver | 57 to 58 | 29 | 9.1 to 9.3 ms | 46% |

So at the foot of the steps the 60 fps test does not just show fewer pictures: the game itself runs at about two thirds of its speed.
The GPU reported 80 degrees and did not use its top speed (680 MHz); the processor was not held back. The drawing thread is the
likely limit, not proven. An automatic fall back to 30 fps when it can't keep up would avoid this; not built.

# Development progress

## 2026-11-16 — Phase 2 foundation

### Completed and verified
- Host C++ unit tests for the game-format sniffer pass (Linux, clang 18).
- GitHub Actions green: host tests, 120 s libFuzzer run (no crashes), JVM unit tests,
  debug APK builds (~26 MB) and contains lib/arm64-v8a/libace360x.so.

### Implemented but unverified (no device yet)
- Android project: Gradle 8.11.1, AGP 8.7.3, Kotlin 2.1, Compose, NDK r29, CMake.
- Native library `libace360x.so`: JNI bridge, Vulkan capability probe, format sniffer over SAF file descriptors.
- Library screen: add/remove SAF folders (persisted), recursive scan, format identification. No launching.
- Device screen: provisional-minimum check, phone info, live thermal status/headroom, Vulkan features.
- About screen: status, legal, privacy, licences.
- GitHub Actions: host tests + 120 s fuzz; Android unit tests + debug APK artifact.

### Blocked
- APK builds in the development workspace (no SDK/NDK access) — handled by GitHub Actions.
- All on-device verification — needs the user's phone.

### Known gaps
- Xenia Canary core not yet included (Phase 3).
- Library results are not cached between launches; rescans on start.
- Single base theme only; theme engine is Phase 9.

### Next priorities
1. Confirm the APK installs/launches on the user's phone (closes Phase 2).
2. Phase 3: add Xenia Canary as a pinned submodule; CMake build of the core for arm64-v8a.

## 2026-11-16 (later) — Phase 3: Xenia Canary core on Android

### Completed and verified (in CI, not on a device)
- Xenia Canary `canary_experimental@28bc50db` compiles **and links** for arm64-v8a with NDK r29:
  a64 JIT backend, PPC frontend, kernel/XAM HLE, VFS, Xenos GPU + Vulkan backend, APU with
  FFmpeg XMA decoder (NEON asm), UI/ImGui, patcher. `libace360x.so` ≈ 24 MB; APK ≈ 50 MB.
- 4 upstream patches (CMake Android branch, no SDL3, Android source bit-rot, shader script).
- Shaders compiled to SPIR-V at build time with the LunarG Vulkan SDK 1.4.363.1.

### Implemented but unverified (needs the user's phone)
- Core self-test on the Device screen: reserve 4.5 GB guest address space, commit/access guest
  pages, start the a64 JIT, translate + run a 3-instruction PowerPC function (expects 42).
- Xenia Android init (`InitializeAndroidAppFromMainThread`) at app start.

### Findings
- Xeo (libaerto/xeo) does not build a CPU backend on ARM64 and stubs FFmpeg; not used.
- `third_party/dxbc` (AMD, no licence grant) — CI now reports whether it is linked.
- Upstream warnings are not fatal on Android yet (`XENIA_DISABLE_WERROR`); to be reviewed.

### Next priorities
1. User installs the APK and runs the self-test; record results in docs/hardware/.
2. Phase 4: Vulkan surface from a SurfaceView, `Emulator` setup with the Vulkan graphics
   system, launch a homebrew XEX, first guest frame.

## 2026-11-16 (evening) — Game launch path, controller input, sound

### Implemented (CI-built, **not yet run on a device**)
- **Launching games**: tapping an ISO or single-file STFS package (CON/LIVE/PIRS) in the Library
  opens `EmulatorActivity` in a separate `:emu` process. It hosts upstream's own `EmulatorApp`
  ("xenia" windowed app: emulator thread, Vulkan graphics system, ImGui window/menus) on a
  native `SurfaceView`, via a Kotlin port of upstream's `WindowedAppActivity`.
- **SAF game files**: patch 0005 lets Xenia open `content://` documents through the whole
  launch path, so no storage permission is needed.
- **Controller input**: `native/host/android_input_driver.cc` (Xenia `InputDriver`, 4 players,
  rumble) + `GamepadMapper`/`GamepadInput` in Kotlin (patch 0006 registers `hid=android`).
- **Sound**: `native/host/aaudio_audio_system.cc` (AAudio, low-latency, 5.1→stereo, reopen on
  device change, silent fallback; patch 0007 registers `apu=aaudio`).
- Xenia log written to the app's files dir (`xenia/xenia.log`) for diagnosis.

### Known gaps
- No on-screen touch controls yet (physical controller needed to play).
- Loose XEX folders, multi-file GoD/SVOD and ZAR can't be launched from SAF yet.
- No in-game overlay of our own; upstream's ImGui menus are what you see.
- No log export UI yet.
- Nothing about game compatibility or speed is known; all titles remain **Untested**.

### Next priorities
1. User test: launch a game, report what happens (screenshot + phone model), and run the
   core self-test.
2. Fix whatever the first device run shows; add log export so failures can be diagnosed.
3. On-screen touch controls; XEX-folder launching via SAF trees.

## 2026-11-17 — Diagnostics and touch controls

### Implemented (CI-built, not yet run on a device)
- **Share diagnostics** (About screen, and a Library banner after an unexpected game exit):
  text report with build/device info, Android `ApplicationExitInfo` exit reasons (native
  crash, low memory…), Xenia log tail and this app's logcat. Shared only via the share sheet.
- **On-screen touch controls** on the game screen: two analog sticks, d-pad, A/B/X/Y,
  LB/RB, LT/RT (digital), LS/RS clicks, Back/Start, haptics; show/hide toggle; touches
  outside the controls still reach Xenia's ImGui menus; a physical controller replaces touch
  as player 1 automatically.

### Known gaps
- Touch layout isn't customisable yet (position/size/opacity); triggers are digital only.
- Still no on-device result for anything — the next step needs the user's phone.

## 2026-11-17 (later) — Settings, thermal notice, library features, fixes

### Implemented (CI-built, not yet run on a device)
- **Settings tab** — every option maps to a verified Xenia cvar or real app behaviour:
  graphics presets (Original / Enhanced / High quality / Custom), internal resolution 1–3×,
  FXAA, CAS/FSR, keep aspect ratio, mute, touch-control visibility/opacity/size, and an
  Advanced guest-VSync switch with a warning. Settings travel to the game process in the
  launch Intent.
- **Thermal notice** on the game screen from Android's thermal status (informational only).
- **Library**: cached results on start, search, sort (name / recently played / most played /
  size), favourites with filter, last-played and playtime per game.
- **Fixes from code review**: Back now asks before quitting (some controllers send Back from
  B, which used to end the game instantly); launching a second game while one is open now
  explains why the old one came back.

### Deliberately not implemented (and why)
- **Eco / Performance / Automatic profiles and frame caps**: in Xenia `vsync` and
  `framerate_limit` pace the guest's vertical blank, so capping them changes game speed. With
  no on-device measurements yet, any profile would be a guess (CLAUDE.md §7, §20).
- **Battery Saver / Balanced graphics presets**: they would be identical to Original today.

### Still missing
- Launching extracted game folders (loose XEX) and multi-file GoD/SVOD — needs a SAF-tree VFS
  device in native code.
- Touch layout editing, analog touch triggers, controller remapping, per-game settings,
  in-game overlay of our own, cover art, the 12-theme engine, ADPF performance hints.
- Any on-device result.

## 2026-11-17 (night) — Extracted games and Games on Demand

### Implemented (CI-built, not yet run on a device)
- Extracted games (folder with `default.xex`) and Games on Demand (STFS header + `.data`
  folder) launch from SAF folders through a new `acetree://` provider: upstream patches 0008
  (generic `ExternalTreeProvider` hook in `xe::filesystem`) and 0009 (SVOD check), native
  `saf_tree_provider.cc`, Kotlin `SafTree`. Design: docs/research/saf-tree-vfs.md.
- Library shows extracted games and GoD titles by folder name; all recognised formats are now
  launchable (rescan needed for entries cached before this build).

### Unverified / risks
- Mount speed of large extracted games over SAF (one query per directory) — unmeasured.
- ZAR archives still go through a plain file path in zarchive and aren't covered.

## 2026-11-18 — ARM64 CPU correctness

### Verified (host, real ARM64 CPU in CI — not a phone)
- Upstream's PPC instruction test suite on the a64 JIT: **170,448 / 170,448 pass**, up from
  147,535 (86.6 %). Every failure was floating point. Report with CI run IDs:
  `docs/reports/cpu/ppc-tests-2026-11-18.md`. The workflow is now a gate.
- Fixes, as upstream patches to offer back:
  - 0010: negated multiply-adds (`fnmadd`/`fnmsub`/`vnmsubfp`) returned un-negated results;
    wrong default-NaN sign; wrong FMA NaN priority; wrong `vmaxfp`/`vminfp` NaN choice.
  - 0011: bit-exact `fres`/`vrefp`/`vlogefp`/`vexptefp` via upstream's `ppc::Estimate*`.
  - 0012: `vmsum3fp128`/`vmsum4fp128` truncate like upstream x64's default path.
- The `vnmsubfp` sign bug alone hit 13,655 test cases. It is common in vector math, so it
  probably affected any title that uses it on ARM64.

### Not measured
- Speed cost of 0011 (a native call per estimate instruction). A NEON table version can come
  later, with before/after numbers.
- Any of this on an Android device; whether any game boots.

### Still needs the user
- First on-device run: Device tab self-test, launch a game, share diagnostics.

## 2026-11-18 (evening) — Theme engine

### Implemented (CI-built and unit-tested, not yet seen on a device)
- 12 themes in `app/.../theme/`: each has its own palette, heading/body fonts (Android system
  fonts only, no new dependency), corner style (rounded/cut, sizes), card style (tonal,
  outlined, glass, glow), motion tokens, icon style, a Canvas background ("ambiance"), and
  component overrides (nav indicator, switch/slider colour roles, progress thickness, focus
  ring). Minimal Luxe deliberately has no background effect.
- Settings → Appearance: theme picker with previews in each theme's own colours, shapes and
  font; accent override (only accents that keep WCAG AA in that theme); background effect;
  reduce motion; corner style; reset. Stored as a diff over the base theme (DataStore
  `theme`, schema v1). The game's quit dialog follows the theme via the launch Intent.
- Motion: tab transitions and ambiance use the theme's tokens; with Android animations off
  (`ANIMATOR_DURATION_SCALE` = 0) or "Reduce motion", durations are 0 and the background is a
  static frame. No ambiance exists in the game process.
- `ThemeTest` (JVM, CI run 44395421531): all 12 themes and every offered accent pass WCAG AA
  (4.5:1) for body, secondary, primary and error text on every surface level, on the
  ambiance tint and on glass cards; focus rings ≥ 3:1; themes differ beyond colour.

### Not verified
- How the themes look and perform on a phone: no screenshots, no frame timing for animated
  backgrounds. Phase 9 needs visual review screenshots from a device.
- ktlint/detekt (CLAUDE.md §4) are still not set up in CI.

## 2026-11-18 (night) — Per-game settings, compatibility database

### Implemented (CI-built and unit-tested, not seen on a device)
- Per-game settings: settings button on each game row. Resolution, anti-aliasing,
  sharpening, picture shape, sound and guest VSync either follow the Settings tab or are
  fixed for that game. Stored as a diff (one small file per game, schema v1). Controller and
  touch options stay global. CI run 44436645746.
- `compat/compat.json` (empty: every title is Untested), `compat/README.md` with the entry
  format, and `scripts/validate-compat.py` run in CI: entries without evidence, with an
  unknown status or with extra fields (e.g. an FPS claim) fail the build.

### Not done
- The app does not read the compatibility DB: it needs the title ID, which we do not extract
  yet (would be a new parser for untrusted files, so it needs fuzzing first).
- Remaining gaps: touch layout editing, analog touch triggers, cover art, ADPF hints,
  in-game overlay, ZAR archives, ktlint/detekt.

## 2026-11-21 — First on-device game launch (user)

### Verified on a device (evidence: docs/reports/device/2026-11-21-first-launch.md)
- App installs and runs on a Samsung SM-S948U1 (SM8850, Adreno 840, Android 17): Library, SAF
  folder scan, theme. Phase 2 "app launches on device" is met.
- Naruto: Rise of a Ninja (disc image via SAF) loads; its XEX runs on the a64 JIT; kernel,
  VFS, AAudio and the Vulkan GPU initialise. No crash in a 3.6 s session. Frames, menu, sound
  and input not yet observed.

### Fixed from that report
- False "ended unexpectedly" banner after a normal quit (marker written after upstream's
  quick_exit). Section headings drawn black on themed screens. Out-of-date Library notice.
- Public `latest-debug` pre-release so the APK downloads without a GitHub account.

## Session 2026-11-22/23 — black picture on the Adreno 840 found and fixed

- Method: GPU frame captures replayed on Mesa lavapipe (reference) and on the phone, with
  diagnostic patches 0013–0020 halving the pipeline each round (presentation → readback →
  resolve → rasterization → pixel stage).
- Root cause (patch 0021): translated pixel shaders declared `gl_SampleMask` without writing
  it; the Qualcomm driver dropped every fragment. Fix: write full coverage at shader start.
- **Verified on device** (build 7dcdd66, screenshots from the tester): title screen and
  gameplay of 555307E5 render. Evidence: `compat/evidence/555307E5-2026-11-23.txt`.
- Not tested: frame rate/speed (no measurements exist), sustained runs, other titles, other
  devices. Controller/touch input during gameplay was not explicitly reported.
- Open: presenter stops painting after swapchain recreation (seen once); banner fix
  unconfirmed; diagnostic cvars from 0016–0020 remain in the build, off by default.
- Tester feedback after the fix: "input controls have a slight lag". Code review of the
  touch → JNI → guest path found no queueing on our side, so the cause is not established.
  Added a measurement instead of guessing: in-game readout of guest-swap FPS, 1 % low,
  frame-time stdev and input→guest delivery time (patch 0023, `emu/PerfStats.kt`, JVM tests).
  **Not yet run on a device; no performance numbers exist.**
- Second title tried by the tester (55530825): menu correct on device (replay matches
  lavapipe); dojo gameplay has black surfaces. The log is flooded with upstream's
  "Invalid upload range" rejection. Hypothesis, untested: those rejected uploads are the
  missing surfaces. Added the upstream escape hatch as a per-game Experimental option to
  test it. Frame captures can't reproduce this (the trace player commits all memory).
  The performance readout has not been reported on yet.

## Session 2026-11-23 (evening) — AceArcade design, stage 1
- Owner asked for the UI/UX of their AceArcade app (AceCore repo, branch `overhaul-0.4`).
  Decisions recorded: rebuild fresh (no GPL code copied), AceArcade's theme set only.
- Done: token model, 17 themes (dark + light), backdrop, glass/bevel/glow surfaces,
  typography, look adjustments, Appearance screen, storage schema 2 (old theme choices reset
  to the default). JVM tests rewritten; the pure-Kotlin part was compiled and run locally
  (10/10). The Compose code is compiled only by CI.
- **Not verified on a device**: how any of it looks. Not built: stage 2 (screen structure),
  stage 3 (motion effects), Dynamic and Custom themes.
- Owner also asked for "all games at a stable 60 fps without issues": answered that this
  cannot be promised (CLAUDE.md §15, §20.3); work continues per title with measurements.
- Owner then asked to "complete everything first" (before testing). Added stage 2
  (navigation, home, dock, covers, game page, settings home/sections, folders screen), stage 3
  (press lift, liquid indicator, delete effect, transitions) and the Dynamic and Custom
  themes. Pure-Kotlin logic and tests run locally (15/15, incl. 3,000 random colour sets);
  Compose code compiled by CI only. **Nothing of the new UI has been seen on a device**, so
  layout problems (spacing, clipping, touch targets, insets) are likely and unverified.
- First device screenshots of the new UI (build b7976e6): home (Steel, Dynamic), game page,
  settings home. Fixed from them in 77eb7c4: ".iso" shown in names, a hard edge between the
  game page's top bar and header wash, a square ripple on dock tabs. Still unseen on device:
  Appearance, glass themes, light mode, other layouts, folders screen, motion.
- First performance readings from the device (13 screenshots) recorded in
  `docs/reports/perf/2026-11-23-first-readings.md`: spot values only. Input delivery is
  5–35 ms; stalls of 400–600 ms after loading; tester reports quick heating.
  Added a per-session summary to diagnostics (not yet run on device). Not done: any heat
  mitigation — none is justified by measurements yet.

## Session 2026-12-09 — stall attribution and a second black-surface hypothesis
- No new device data since 2026-11-23. Read upstream to find what can stall a frame and what
  can draw black: guest code translation, shader translation, pipeline creation, and
  placeholder pipelines (transparent black) that upstream keeps if the real one fails.
- Added patch 0025 (counters and timers, no behaviour change), the extended performance
  sample, stall attribution and placeholder counts in the session summary, and the per-game
  Experimental option "Wait for shaders".
- Checked here: patched core builds for Linux x86-64; both reference replays give the same
  values as before (57,819 and 44,576 of 60,433); Kotlin statistics tests run locally (6/6).
- **Not tested**: anything on the phone. Both black-surface hypotheses and the cause of the
  stalls remain unverified. Found and documented: upstream never writes its driver pipeline
  cache file (CLAUDE.md §4 corrected to say so).

## Session 2026-12-27 — black surfaces in 55530825: uploads rejected by page state (patch 0026)
- Tester sent two screenshots, no diagnostics report: dojo with one character's body black,
  title screen with the foreground buildings black and the trees without leaves. Readout in
  the screenshots: dojo 38.4 FPS (1 % low 3.0, ±55.8 ms), input→game 12 ms (max 17); title
  26.4 FPS (1 % low 2.0, ±64.9 ms). Build and per-game options in use are **not known**, so
  neither black-surface test from 2026-12-09 can be scored from this.
- Re-read the evidence already in hand (`docs/research/gpu-memory-uploads.md`): the 2,807
  "Invalid upload range" lines of 2026-11-23 are 22 ranges rejected again every frame; the
  menu capture replayed on the same phone draws the buildings that live play draws black;
  the replayer differs from live play in that nothing is rejected. That favours the
  rejections over stand-in pipelines as the cause. Not confirmed on the device.
- Patch 0026: a second, read-only host view of guest physical memory that guest protection
  never touches; the Vulkan shared memory uploads through it instead of rejecting ranges
  whose pages the guest's tables mark inaccessible, and logs those pages' state. cvar
  `ace_gpu_read_inaccessible_pages` (default true; false = upstream).
- Removed the per-game option "Missing graphics fix" (`gpu_allow_invalid_upload_range`): the
  default now covers it, without reading through a view the guest can make unreadable.
  Old saved files that carry its key still load (JVM test `RemovedGpuReadOptionTest`).
- Checked here (Linux x86-64, clang 20, Mesa lavapipe; local-only edit to the trace player
  that leaves guest physical memory unallocated, so every upload comes from "inaccessible"
  pages; not part of any patch):

  | Capture | Memory | Behaviour | Result |
  |---|---|---|---|
  | 55530825 menu (a) | allocated | patched | 57,819 of 60,433; image A (reference, as before) |
  | 55530825 menu (a) | unallocated | upstream (`=false`) | uploads rejected, draws fail ("Failed to request index buffer", "Failed in backend"), swap texture fails to load, **no image** |
  | 55530825 menu (a) | unallocated | patched | image **byte-identical** to A |
  | 55530825 menu (b) | allocated / unallocated | patched | 57,883; images byte-identical to each other |
  | 555307E5 fight | allocated / unallocated | patched | 44,576 (as before); images byte-identical to each other |

  In the unallocated runs the "guest memory sample" figure is lower or zero although the
  image is right: upstream skips the CPU readback of a resolve when its destination is not
  writable in the guest's tables (`vulkan_command_processor.cc`, "Skip all the GPU readback
  work if the destination memory isn't writable"). The image file comes from the host
  texture, so it is the valid comparison there.
  Shaders for this local build were compiled with the distro's glslang and spirv-opt
  (without `--canonicalize-ids`, which that spirv-opt lacks), not the pinned SDK.
- **Not tested**: anything on the phone; the case where the guest has protected pages (as
  opposed to never allocating them) — it rests on a host mapping keeping its own protection,
  which no test here exercises; Kotlin changes were not compiled locally (CI does).
- Known limit, unchanged by this patch: pages the guest's tables mark inaccessible get no
  write watch, so data rewritten in place after its first upload would go stale.

## Session 2026-12-27 (second) — patch 0026 seen on device; stale data from unwatched pages (patch 0027)
- Tester screenshot of 55530825's dojo after updating (build not recorded; again no
  diagnostics report): both characters drawn with their textures — the black bodies are
  gone. New defect in the same screenshot: a few very large black triangles across the
  scene and part of one character's clothing missing. Readout: 35.6 FPS (1 % low 2.6,
  ±55.0 ms). The two captures sent are frame 450 (a logo) and frame 900 (main menu), not
  the dojo; both replay correctly here.
- Reading (not confirmed on the device): pages the guest's tables mark inaccessible get no
  write watch, so after 0026 their data was uploaded once and never refreshed; memory the
  game reuses for the next scene leaves the GPU with mixed old and new pages. Details:
  `docs/research/gpu-memory-uploads.md`.
- Patch 0027: uploads from such pages are recorded with a hash of the guest memory and
  compared again once per frame (at the first request, or in turn at swap within a
  2,048 KB budget); a changed range is invalidated as a watch would have done.
- Checked here (Linux x86-64, Mesa lavapipe, the new menu capture; local-only edits, not in
  any patch: guest memory left unallocated; the frame replayed several times; for the
  first two passes the GPU is given zeros and the recorded hash is altered, i.e. "RAM held
  something else when this was uploaded"; later passes write the captured memory without
  reporting it, as live play does on unwatched pages):

  | Run | Result |
  |---|---|
  | normal replay (reference) | image R |
  | stale state only (2 passes) | broken image |
  | stale, then 2 passes, comparison off (`ace_gpu_poll_unwatched_ranges=false`) | still broken (flat colour bands) |
  | stale, then 1 pass, comparison on, unlimited budget | scene drawn, some textures still stale |
  | stale, then 2 passes, comparison on, unlimited budget | **byte-identical to R** |
  | stale, then 8 passes, default budget | not yet identical |
  | stale, then 20 passes, default budget | **byte-identical to R** |

  Normal replays of the three earlier captures are unchanged (57,819 and 44,576 of 60,433;
  images byte-identical to before).
- **Not tested**: anything on the phone — whether the stretched triangles are this, and what
  the comparison costs per frame there. The dojo scene itself has not been replayed (no
  capture of it exists). Hashing cost was not measured here either.
- Still missing from the tester: a diagnostics report from a session with these builds. It
  holds the page-state lines of patch 0026, the statistics line of 0027 and the heat and
  stall summary; without it the cause of the inaccessible pages stays unknown.
- The diagnostics report button is now also the first card of Settings → Device and
  diagnostics (it was only under About; the tester has been sending frame captures from
  the Device screen instead of reports). Kotlin change, not compiled locally.

## Session 2026-12-27 (third) — first full device report; shader storage never reused on Android (patch 0028)
- Tester sent a screenshot and, for the first time since the session summary exists, a
  diagnostics report (build 41d93b0, 95 s in 55530825's dojo), plus the two fixed-moment
  captures. Screenshot: both characters and the stage drawn correctly, no stretched
  triangles (one camera position, one stage).
- Device numbers recorded in `docs/reports/perf/2026-12-27-session-41d93b0.md`: average
  45.3 FPS, 6 stalls of 100 ms or longer (longest 1,222 ms), thermal status 2 after 89 s;
  stall seconds are dominated by pipeline creation on the draw thread (485 ms per second
  against 12 ms code and 34 ms shaders). All 329 stand-in pipelines were replaced, so the
  stand-in hypothesis for black surfaces is closed.
- Why the uploads were refused (`docs/research/gpu-memory-uploads.md`, device data): in all
  32 logged cases the range is a texture's mip chain that runs 1–3 pages past the end of
  the game's allocation. Patch 0027 costs 102–116 microseconds per frame there and found
  one change in the session.
- Compat entry 55530825 updated to build 41d93b0 with new evidence; status stays In-game.
- Found in the same report and in all eight earlier ones: "Loaded 0 shaders from storage",
  "Loaded 0 pipeline descriptions". Upstream reads the storage header right after
  `fopen(..., "a+b")`; bionic starts such a stream at the end of the file, so the header
  read fails and the storage is truncated at every launch. Patch 0028 seeks explicitly,
  and adds a marker file so that a load that does not complete is not repeated.
- Checked here: upstream's `ShaderStorageWriter` run three times over one folder, normally
  and with `fopen` wrapped to behave like bionic's: descriptions loaded 0 / 0 / 0 before
  the patch and 0 / 10 / 15 with it under bionic-like `fopen`; 0 / 10 / 15 both ways under
  glibc. The patched core compiles on Linux x86-64.
- **Not tested**: the patch on a phone. The load path (stored shaders translated, stored
  pipelines compiled in the background at launch) has never run on this device, so both
  its benefit and its behaviour are unknown until a report from a second launch. The
  marker file's discard path was not exercised by any test. The driver's own pipeline
  cache is still never saved.
- Heat: one data point only (status 2 after 89 s). No mitigation written.

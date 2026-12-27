# Performance measurement (in-game readout)

Status: **Implemented (unverified on device)**.

## What is measured
- **Frames**: guest swaps — each `PM4_XE_SWAP` the game issues
  (`xenia-upstream/src/xenia/gpu/pm4_command_processor_implement.h`,
  `ExecutePacketType3_XE_SWAP`). Patch 0023 records the interval between consecutive swaps
  with `std::chrono::steady_clock` in a 256-entry ring (`xenia/gpu/ace_frame_stats.h`).
  Host presents (which may repeat a guest frame) are not counted, so nothing interpolated or
  duplicated can inflate the number (CLAUDE.md §20.3).
- **Input delivery**: time from a controller/touch state change arriving in
  `native/host/android_input_driver.cc` (`SetPadState`) to the game's next `XInputGetState`
  read of that pad (`AndroidInputDriver::GetState`). This is the "input → guest delivery"
  budget of §7. It does **not** include the touch screen's own latency, the frames the game
  takes to react, or display latency, so it is a lower bound on what a player feels.

## Derived numbers (`emu/PerfStats.kt`, JVM-tested)
Over the last 600 frames: average FPS, FPS of the slowest 1 % of frames, frame-time standard
deviation. Per 1 s sample: average and maximum input delivery time.

## Not measured yet
- Emulation speed %: with guest VSync on, upstream paces the guest's vertical blank from a
  host timer, so guest time does not visibly slow down; a title's target frame rate is not
  known to the emulator. Reporting a percentage would be a guess.
- Choreographer/display-side pacing and end-to-end latency (needs external measurement).

## Stall attribution (patch 0025) — Implemented (unverified on device)
First device readings showed single frames of 400–600 ms after loading
(`docs/reports/perf/2026-11-23-first-readings.md`). Candidates, from reading upstream:
- **Guest code translation**: `Processor::DemandFunction` → `frontend_->DefineFunction`
  compiles a guest function the first time it runs (`cpu/processor.cc`).
- **Shader translation**: `VulkanPipelineCache::TranslateAnalyzedShader`.
- **Pipeline creation on the draw path**: `VulkanPipelineCache::ConfigurePipeline`. With
  `async_shader_compilation` (upstream default: on) the draw gets a *placeholder* pipeline
  whose pixel shader writes transparent black (`gpu/shaders/placeholder.ps.glsl`) and the
  real one is built on a creation thread; if the real one fails, upstream keeps the
  placeholder "permanently" (`CreationThread`, warning "placeholder will remain in use").

Patch 0025 counts and times each of these; the session summary reports totals and compares
the seconds that contained a stall (a frame ≥ 100 ms) with the others. Limits: code
translation is summed over all guest threads, and a 1 s sample can't prove a cause — it
shows what coincides with stalls.

### Second hypothesis for the black surfaces in 55530825
Black character parts could be placeholders that were never replaced (failed or still
queued), rather than the "Invalid upload range" rejections. The summary's placeholder
counts and the per-game Experimental option "Wait for shaders"
(`async_shader_compilation=false`) test this. **Untested.**

### Shader storage was never read back on Android (patch 0028)
Upstream keeps, per title, the guest shaders (`<title>.xsh`) and the pipeline descriptions
(`<title>.fbo.vk.xpso`) it has seen, and at the next launch translates and compiles them in
the background while the game starts (`Emulator::CompleteLaunch` → `GraphicsSystem::
InitializeShaderStorage(..., blocking=false)`), so that first-time work is paid once.

On the phone this never happened. Every diagnostics report from 2026-11-21 to 2026-12-27
(nine reports, many launches of the same two titles) has
"Loaded 0 shaders from storage" and "Loaded 0 pipeline descriptions".

Cause: `gpu/shader_storage.h`, `ShaderStorageWriter::InitializeShaderStorage` opens both
files with `fopen(path, "a+b")` and immediately `fread`s the header. For a stream opened in
append mode the initial position is implementation-defined (C standard). glibc and the
Windows runtime start reading at the beginning. bionic's `fopen` ends with
`if ((mode_flags & O_APPEND) != 0) __sseek64(fp, 0, SEEK_END);` ("we need to set the read
position manually", `libc/stdio/stdio.cpp`). So on Android the read returns nothing, the
header counts as invalid, and the code truncates the file to zero and writes a new header
— discarding the previous session's data at every launch.

Fix: seek to the start before reading, and to the end before the first append.

Test here (not on a phone): a small program that runs upstream's `ShaderStorageWriter`
three times over one cache folder (10 descriptions written in launch 1, 5 in launch 2),
linked once normally and once with `fopen` wrapped to seek to the end for append modes, as
bionic does. Descriptions loaded at launch 1 / 2 / 3:

| | before the patch | with the patch |
|---|---|---|
| glibc `fopen` | 0 / 10 / 15 | 0 / 10 / 15 |
| bionic-like `fopen` | 0 / 0 / 0 | 0 / 10 / 15 |

Expected effect on the phone, **not measured yet**: from the second launch of a title on,
the pipelines met before are compiled during start-up instead of on the draw thread during
play. "Before" numbers: `docs/reports/perf/2026-12-27-session-41d93b0.md` (337 pipelines
made while a draw waited, 4,307 ms; 6 stalls of 100 ms or longer in 95 s). The "after" is
the same table from a second launch on a build with the patch.

Risk taken into account: the load path has never run on this phone. If loading the storage
should end the process, it would do so at every launch, so a marker file exists while the
load runs and a leftover marker makes the next launch discard that title's storage once.
A player who quits during those first seconds also leaves the marker and loses the stored
data once.

### Known gap: driver pipeline cache is not persisted
Upstream loads a `VkPipelineCache` file in `InitializeShaderStorage` but only writes it in
`ShutdownShaderStorage`, and `EmulatorApp::OnDestroy` ends the process with
`std::quick_exit`, so the file is never written (on any platform, as far as the code
shows). With patch 0028 the stored pipelines are compiled again at each launch, from
scratch as far as the driver is concerned. Saving the driver cache would shorten that; it
is an optimisation and waits for numbers from a launch with 0028 (CLAUDE.md §7).


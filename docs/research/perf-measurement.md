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

### Known gap: driver pipeline cache is not persisted
Upstream loads a `VkPipelineCache` file in `InitializeShaderStorage` but only writes it in
`ShutdownShaderStorage`, and `EmulatorApp::OnDestroy` ends the process with
`std::quick_exit`, so the file is never written (on any platform, as far as the code
shows). Shader and pipeline *descriptions* are stored incrementally and replayed at the
next start. Saving the driver cache is an optimisation and waits for before/after numbers
(CLAUDE.md §7).


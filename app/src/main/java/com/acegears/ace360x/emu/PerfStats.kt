package com.acegears.ace360x.emu

import kotlin.math.sqrt

/**
 * Measured performance of the running game (CLAUDE.md §7). Pure Kotlin so the maths is
 * unit-tested on the JVM. "Frames" are frames the game itself finished (guest swaps),
 * never interpolated or repeated frames.
 */
data class PerfSummary(
    /** Frames the game finished in the window. */
    val frames: Int,
    /** Average frames per second over the window; null without frames. */
    val avgFps: Double?,
    /** FPS equivalent of the slowest 1 % of frames (at least the single slowest frame). */
    val low1Fps: Double?,
    /** Standard deviation of frame time, in milliseconds. */
    val frameTimeStdevMs: Double?,
    /** Average and longest wait between a touch/button change and the game reading it, ms. */
    val inputAvgMs: Double?,
    val inputMaxMs: Double?,
    /** How often the game read the controller, per second of the window. */
    val pollsPerSecond: Double?,
) {
    /** One short line for the on-screen readout. */
    fun line(): String {
        if (avgFps == null) return "No frames from the game yet"
        val fps = "%.1f FPS (1%% low %.1f, ±%.1f ms)".format(avgFps, low1Fps, frameTimeStdevMs)
        val input = if (inputAvgMs != null) {
            " · input→game %.0f ms (max %.0f)".format(inputAvgMs, inputMaxMs)
        } else {
            ""
        }
        return fps + input
    }
}

/**
 * One sample from NativeBridge.drainPerf(), covering about a second. The array layout is
 * defined in native/host/jni_bridge.cpp (nativeDrainPerf): four input values, the nine
 * work counters of xe::ace::WorkStats, then the frame intervals.
 */
class PerfSample private constructor(private val raw: LongArray) {
    val inputChanges: Long get() = raw[0]
    val inputMicros: Long get() = raw[1]
    val inputMaxMicros: Long get() = raw[2]
    val controllerReads: Long get() = raw[3]

    /** Guest code translated to host code for the first time (all threads together). */
    val jitFunctions: Long get() = raw[4]
    val jitMicros: Long get() = raw[5]
    val shaders: Long get() = raw[6]
    val shaderMicros: Long get() = raw[7]

    /** Graphics pipelines created while a draw call waited for them. */
    val drawThreadPipelines: Long get() = raw[8]
    val drawThreadPipelineMicros: Long get() = raw[9]

    /** Stand-ins that draw black until the real pipeline is ready; "stuck" ones never are. */
    val placeholdersCreated: Long get() = raw[10]
    val placeholdersReplaced: Long get() = raw[11]
    val placeholdersStuck: Long get() = raw[12]

    /** Time between consecutive frames the game finished, in microseconds, oldest first. */
    val frameIntervals: List<Long> get() = raw.asList().subList(HEADER, raw.size).filter { it > 0 }

    companion object {
        const val INPUT_FIELDS = 4
        const val WORK_FIELDS = 9
        const val HEADER = INPUT_FIELDS + WORK_FIELDS

        /** Null when [raw] is not a complete sample (older or newer native code). */
        fun parse(raw: LongArray): PerfSample? = if (raw.size >= HEADER) PerfSample(raw) else null

        /** Builds the raw form; for tests. */
        fun raw(input: LongArray = LongArray(INPUT_FIELDS), work: LongArray = LongArray(WORK_FIELDS), vararg intervals: Long): LongArray {
            require(input.size == INPUT_FIELDS && work.size == WORK_FIELDS)
            return input + work + intervals
        }
    }
}

object PerfStats {

    /** Keeps the most recent [WINDOW] frame intervals so the 1 % low has enough samples. */
    const val WINDOW = 600

    /**
     * @param raw a sample from NativeBridge.drainPerf()
     * @param history frame intervals (µs) kept from earlier samples; updated in place
     */
    fun summarize(raw: LongArray, history: ArrayDeque<Long>): PerfSummary {
        val sample = PerfSample.parse(raw) ?: return PerfSummary(0, null, null, null, null, null, null)
        val intervals = sample.frameIntervals
        history.addAll(intervals)
        while (history.size > WINDOW) history.removeFirst()

        val delivered = sample.inputChanges
        val inputAvg = if (delivered > 0) sample.inputMicros.toDouble() / delivered / 1000.0 else null
        val inputMax = if (delivered > 0) sample.inputMaxMicros / 1000.0 else null

        if (history.isEmpty()) return PerfSummary(0, null, null, null, inputAvg, inputMax, null)
        val totalUs = history.sum().toDouble()
        val meanUs = totalUs / history.size
        val variance = history.sumOf { (it - meanUs) * (it - meanUs) } / history.size
        val slowestCount = maxOf(1, history.size / 100)
        val slowestMeanUs = history.sortedDescending().take(slowestCount).average()
        val newFrames = intervals.size
        val newUs = intervals.sum().toDouble()
        return PerfSummary(
            frames = history.size,
            avgFps = 1_000_000.0 / meanUs,
            low1Fps = 1_000_000.0 / slowestMeanUs,
            frameTimeStdevMs = sqrt(variance) / 1000.0,
            inputAvgMs = inputAvg,
            inputMaxMs = inputMax,
            pollsPerSecond = if (newFrames > 0 && newUs > 0) sample.controllerReads * 1_000_000.0 / newUs else null,
        )
    }
}

/**
 * Running totals for one play session, written to the diagnostics report so a session's
 * numbers don't depend on screenshots (CLAUDE.md §7, §11). Pure Kotlin; fed once a second.
 */
class PerfSession(private val title: String) {
    private var frames = 0L
    private var frameMicros = 0L
    private var hitches = 0
    private var worstFrameMicros = 0L
    private var inputChanges = 0L
    private var inputMicros = 0L
    private var inputMaxMicros = 0L
    private var seconds = 0
    private var hottestStatus = 0
    private var secondsWarm = 0
    private var firstWarmAtSecond = -1
    private var headroomMax = Float.NaN

    // First-time work (see PerfSample), in total and split by whether the second had a stall.
    private val work = LongArray(PerfSample.WORK_FIELDS)
    private var stallSeconds = 0
    private val stallSecondMicros = LongArray(3)
    private val calmSecondMicros = LongArray(3)

    /**
     * @param raw a sample from NativeBridge.drainPerf()
     * @param thermalStatus PowerManager.THERMAL_STATUS_* at this moment
     * @param headroom PowerManager.getThermalHeadroom (1.0 = throttling starts), or NaN if unknown
     */
    fun add(raw: LongArray, thermalStatus: Int, headroom: Float) {
        seconds++
        PerfSample.parse(raw)?.let { s ->
            inputChanges += s.inputChanges
            inputMicros += s.inputMicros
            inputMaxMicros = maxOf(inputMaxMicros, s.inputMaxMicros)
            var stalled = false
            for (us in s.frameIntervals) {
                frames++
                frameMicros += us
                if (us >= HITCH_MICROS) {
                    hitches++
                    stalled = true
                }
                worstFrameMicros = maxOf(worstFrameMicros, us)
            }
            val values = longArrayOf(
                s.jitFunctions, s.jitMicros, s.shaders, s.shaderMicros, s.drawThreadPipelines,
                s.drawThreadPipelineMicros, s.placeholdersCreated, s.placeholdersReplaced, s.placeholdersStuck,
            )
            for (i in values.indices) work[i] += values[i]
            val bucket = if (stalled) stallSecondMicros else calmSecondMicros
            bucket[0] += s.jitMicros
            bucket[1] += s.shaderMicros
            bucket[2] += s.drawThreadPipelineMicros
            if (stalled) stallSeconds++
        }
        hottestStatus = maxOf(hottestStatus, thermalStatus)
        if (thermalStatus >= ThermalMessages.PowerManager_THERMAL_STATUS_MODERATE) {
            secondsWarm++
            if (firstWarmAtSecond < 0) firstWarmAtSecond = seconds
        }
        if (!headroom.isNaN() && (headroomMax.isNaN() || headroom > headroomMax)) headroomMax = headroom
    }

    val averageFps: Double? get() = if (frameMicros > 0) frames * 1_000_000.0 / frameMicros else null

    /** A few plain lines for the diagnostics report. */
    fun report(): String = buildString {
        appendLine("Game: $title")
        appendLine("Measured for: ${seconds / 60} min ${seconds % 60} s")
        val fps = averageFps
        if (fps == null) {
            appendLine("Frames: none finished by the game")
        } else {
            appendLine("Frames: $frames, average %.1f FPS".format(fps))
            appendLine("Stalls of ${HITCH_MICROS / 1000} ms or longer: $hitches (longest frame ${worstFrameMicros / 1000} ms)")
        }
        if (inputChanges > 0) {
            appendLine(
                "Input reaching the game: average %.0f ms, longest %.0f ms over $inputChanges changes"
                    .format(inputMicros / 1000.0 / inputChanges, inputMaxMicros / 1000.0),
            )
        } else {
            appendLine("Input reaching the game: no input was read")
        }
        appendLine(
            "Heat: highest Android thermal status $hottestStatus (0 none … 6 shutdown); warm or hotter for " +
                "$secondsWarm s" + if (firstWarmAtSecond >= 0) ", first after $firstWarmAtSecond s" else "",
        )
        if (!headroomMax.isNaN()) appendLine("Highest thermal headroom reading: %.2f (1.00 = throttling starts)".format(headroomMax))
        appendLine(
            "First-time work in total: game code translated ${work[0]} functions in ${ms(work[1])} ms; shaders " +
                "${work[2]} in ${ms(work[3])} ms; pipelines made while a draw waited ${work[4]} in ${ms(work[5])} ms",
        )
        // What was going on in the seconds that had a stall, compared with the rest. Code
        // translation is summed over all game threads, so it can exceed 1000 ms per second.
        val calmSeconds = seconds - stallSeconds
        fun perSecond(bucket: LongArray, n: Int) =
            if (n > 0) "code %d, shaders %d, pipelines %d".format(bucket[0] / 1000 / n, bucket[1] / 1000 / n, bucket[2] / 1000 / n) else "none"
        appendLine("Per second in the $stallSeconds seconds with a stall (ms): ${perSecond(stallSecondMicros, stallSeconds)}")
        appendLine("Per second in the $calmSeconds other seconds (ms): ${perSecond(calmSecondMicros, calmSeconds)}")
        val waiting = work[6] - work[7] - work[8]
        appendLine(
            "Stand-in shaders (draw black until the real one is ready): ${work[6]} used, ${work[7]} replaced, " +
                "${work[8]} failed for good, $waiting still waiting at the end",
        )
    }

    private fun ms(micros: Long) = micros / 1000

    companion object {
        /** A frame this long is felt as a stall. */
        const val HITCH_MICROS = 100_000L
    }
}

package com.signa.data

import com.signa.gesture.ClipCutter
import com.signa.gesture.ClipCutterConfig
import com.signa.gesture.ClipStatus
import com.signa.gesture.CutClip
import com.signa.perception.LandmarkFrame
import kotlin.random.Random

/** Settings of one guided capture session (task D1 §4.2). */
data class CaptureSettings(
    val signs: List<String>,
    val repeats: Int = 5,
    val countdownUs: Long = 3_000_000,
    val resultUs: Long = 1_500_000,
    /** This many missed prompts in a row pause the session: the signer has probably stepped away. */
    val autoPauseAfterMisses: Int = 3,
    val cutter: ClipCutterConfig = ClipCutterConfig(),
) {
    init {
        require(signs.isNotEmpty()) { "the word list is empty" }
        require(signs.size == signs.toSet().size) { "the word list has duplicates" }
        require(repeats in 1..50) { "repeats must be 1..50" }
    }

    companion object {
        /** One sign per line; blank lines and surrounding spaces are dropped, duplicates removed. */
        fun parseWordList(text: String): List<String> =
            text.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
}

/** One sign shown to the signer. [id] is unique in the session; the clip for it carries the same id. */
data class Prompt(val id: Int, val sign: String, val round: Int, val repeat: Int)

/** What the capture screen shows. */
sealed interface CapturePhase {
    data object NotStarted : CapturePhase
    /** Countdown before [prompt]; signing starts at [endsUs]. */
    data class Countdown(val prompt: Prompt, val endsUs: Long) : CapturePhase
    /** Waiting for / recording the sign. [recording] once hands have been seen long enough. */
    data class Signing(val prompt: Prompt, val recording: Boolean) : CapturePhase
    /** The result of [prompt]'s clip, shown until [untilUs]. */
    data class Result(val prompt: Prompt, val status: ClipStatus, val untilUs: Long) : CapturePhase
    /** End of a round; waits for the signer (remote press or tap). */
    data class RoundBreak(val roundDone: Int, val rounds: Int) : CapturePhase
    data object Paused : CapturePhase
    data object Done : CapturePhase
}

/** Receives the session-log lines the machine produces (the recorder in the app, a list in tests). */
interface CaptureSink {
    fun prompt(shownUs: Long, prompt: Prompt)
    fun clip(atUs: Long, prompt: Prompt, clip: CutClip)
    fun mark(atUs: Long, promptId: Int, mark: String)
}

/**
 * The guided capture session (task D1 §4.2): prompts in shuffled rounds, countdown, automatic clip
 * cutting, redo/pause from the remote, round breaks. Each sign is done once per round; a missed,
 * too-long, not-at-rest or redone clip puts its sign back at the end of the current round.
 *
 * Pure logic: time comes in through [tick] and frame timestamps (app timeline), output goes to the
 * [sink]. Call from one thread.
 */
class CaptureMachine(
    private val settings: CaptureSettings,
    private val sink: CaptureSink,
    private val random: Random = Random.Default,
) {
    private val cutter = ClipCutter(settings.cutter)
    private var round = 0
    private val queue = ArrayDeque<String>()
    private val keptPerSign = mutableMapOf<String, Int>() // sign -> clips kept so far
    private var nextId = 1
    private var lastKept: Prompt? = null
    private var pausedFrom: CapturePhase? = null
    private var missesInRow = 0

    /** True while paused because of [CaptureSettings.autoPauseAfterMisses] missed prompts in a row. */
    var autoPaused = false
        private set

    var phase: CapturePhase = CapturePhase.NotStarted
        private set

    /** Prompts shown so far. */
    var promptsShown = 0
        private set

    /** Kept clips so far (redone ones not counted). */
    val keptCount: Int get() = keptPerSign.values.sum()

    /** Signs left in the current round, including the current one. */
    val leftInRound: Int get() = queue.size + if (phase is CapturePhase.Countdown || phase is CapturePhase.Signing) 1 else 0

    val rounds: Int get() = settings.repeats

    fun start(nowUs: Long) {
        check(phase == CapturePhase.NotStarted) { "already started" }
        startRound(1, nowUs)
    }

    fun onFrame(frame: LandmarkFrame) {
        val p = phase as? CapturePhase.Signing ?: return
        val clip = cutter.onFrame(frame)
        if (clip != null) finishClip(p.prompt, clip, frame.timestampUs)
        else if (cutter.isRecording != p.recording) phase = p.copy(recording = cutter.isRecording)
    }

    fun tick(nowUs: Long) {
        when (val p = phase) {
            is CapturePhase.Countdown -> if (nowUs >= p.endsUs) {
                cutter.arm(p.endsUs)
                phase = CapturePhase.Signing(p.prompt, recording = false)
            }
            is CapturePhase.Signing -> cutter.onTime(nowUs)?.let { finishClip(p.prompt, it, nowUs) }
            is CapturePhase.Result -> if (nowUs >= p.untilUs) {
                if (missesInRow >= settings.autoPauseAfterMisses) {
                    missesInRow = 0
                    autoPaused = true
                    pausedFrom = null // resume shows the next prompt
                    phase = CapturePhase.Paused
                } else {
                    next(nowUs)
                }
            }
            else -> Unit
        }
    }

    /**
     * Remote short press. In a round break: continue. Otherwise: mark the last kept clip `redo` (once)
     * and put its sign back in the current round. Returns what it did, for the screen.
     */
    fun press(nowUs: Long): String? = when (phase) {
        is CapturePhase.RoundBreak -> { startRound(round + 1, nowUs); "next round" }
        CapturePhase.Paused, CapturePhase.Done, CapturePhase.NotStarted -> null
        else -> lastKept?.let { k ->
            sink.mark(nowUs, k.id, "redo")
            keptPerSign[k.sign] = (keptPerSign[k.sign] ?: 1) - 1
            queue.addLast(k.sign)
            lastKept = null
            "redo \"${k.sign}\""
        }
    }

    /** Remote long press or the pause button: pause, or resume where it was. */
    fun togglePause(nowUs: Long) {
        when (val p = phase) {
            CapturePhase.Paused -> {
                autoPaused = false
                val from = pausedFrom
                pausedFrom = null
                when (from) {
                    is CapturePhase.RoundBreak -> phase = from
                    is CapturePhase.Countdown, is CapturePhase.Signing -> showPrompt(promptOf(from).sign, nowUs) // fresh prompt
                    else -> next(nowUs)
                }
            }
            CapturePhase.NotStarted, CapturePhase.Done -> Unit
            else -> {
                cutter.cancel() // an interrupted prompt gets no clip line; it is shown again on resume
                pausedFrom = p
                phase = CapturePhase.Paused
            }
        }
    }

    fun stop() {
        cutter.cancel()
        phase = CapturePhase.Done
    }

    private fun startRound(r: Int, nowUs: Long) {
        round = r
        queue.clear()
        queue.addAll(settings.signs.shuffled(random))
        next(nowUs)
    }

    private fun next(nowUs: Long) {
        val sign = queue.removeFirstOrNull()
        when {
            sign != null -> showPrompt(sign, nowUs)
            round >= settings.repeats -> { phase = CapturePhase.Done; lastKept = null }
            else -> phase = CapturePhase.RoundBreak(round, settings.repeats)
        }
    }

    private fun showPrompt(sign: String, nowUs: Long) {
        val prompt = Prompt(nextId++, sign, round, (keptPerSign[sign] ?: 0) + 1)
        promptsShown++
        sink.prompt(nowUs, prompt)
        phase = CapturePhase.Countdown(prompt, nowUs + settings.countdownUs)
    }

    private fun finishClip(prompt: Prompt, clip: CutClip, nowUs: Long) {
        sink.clip(nowUs, prompt, clip)
        missesInRow = if (clip.status == ClipStatus.MISSED) missesInRow + 1 else 0
        if (clip.status == ClipStatus.KEPT) {
            keptPerSign[prompt.sign] = (keptPerSign[prompt.sign] ?: 0) + 1
            lastKept = prompt
        } else {
            queue.addLast(prompt.sign)
        }
        phase = CapturePhase.Result(prompt, clip.status, nowUs + settings.resultUs)
    }

    private fun promptOf(p: CapturePhase): Prompt = when (p) {
        is CapturePhase.Countdown -> p.prompt
        is CapturePhase.Signing -> p.prompt
        is CapturePhase.Result -> p.prompt
        else -> error("no prompt in $p")
    }
}

package com.signa.language

import com.signa.gesture.Recognition

/**
 * Groups recognised signs into utterances (task L1 §4.3): an utterance ends when no new sign has
 * started for [pauseUs] after the last one ended, or when the signer taps Done. Times are capture
 * times on the app timeline. Not thread-safe; call from one coroutine.
 */
class UtteranceCollector(private val pauseUs: Long = 1_500_000) {
    init {
        require(pauseUs > 0) { "pause must be positive" }
    }

    private val signs = ArrayList<Recognition>()

    val pending: List<Recognition> get() = signs.toList()

    /**
     * Adds a sign. If it starts after a pause, the previous utterance is finished first and returned;
     * the new sign starts the next one.
     */
    fun add(r: Recognition): List<Recognition>? {
        val finished = if (signs.isNotEmpty() && r.startUs - signs.last().endUs >= pauseUs) take() else null
        signs += r
        return finished
    }

    /** Call regularly (e.g. per frame) with the current capture time; returns the utterance once the pause has passed. */
    fun onTime(nowUs: Long): List<Recognition>? =
        if (signs.isNotEmpty() && nowUs - signs.last().endUs >= pauseUs) take() else null

    /** The signer tapped Done: finish now. */
    fun done(): List<Recognition>? = if (signs.isEmpty()) null else take()

    fun reset() = signs.clear()

    private fun take(): List<Recognition> = signs.toList().also { signs.clear() }
}

package com.signa.camera

import android.os.SystemClock

/**
 * The app timeline every timestamp is converted to: `SystemClock.elapsedRealtimeNanos()`
 * in microseconds. Same base as Android SensorEvent and BLE scan timestamps, and it keeps
 * counting during deep sleep. Glasses and wristband times are mapped onto it (protocol §6).
 */
object AppClock {
    fun nowNs(): Long = SystemClock.elapsedRealtimeNanos()
    fun nowUs(): Long = nowNs() / 1_000
}

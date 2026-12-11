package com.signa.fusion

/**
 * One IMU reading from the wristband, on the app timeline (device capture time mapped through time
 * sync, AGENTS.md §6). Placeholder shape for M1: recognizers accept IMU samples but none use them
 * until M3 defines the wristband protocol.
 *
 * @property accel acceleration x, y, z in m/s².
 * @property gyro angular rate x, y, z in rad/s.
 */
data class ImuSample(val timestampUs: Long, val accel: FloatArray, val gyro: FloatArray) {
    init {
        require(accel.size == 3 && gyro.size == 3) { "accel and gyro have 3 axes" }
    }

    override fun equals(other: Any?): Boolean =
        other is ImuSample && timestampUs == other.timestampUs && accel.contentEquals(other.accel) && gyro.contentEquals(other.gyro)

    override fun hashCode(): Int = (timestampUs.hashCode() * 31 + accel.contentHashCode()) * 31 + gyro.contentHashCode()
}

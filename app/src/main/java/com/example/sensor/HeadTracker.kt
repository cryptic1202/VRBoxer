package com.example.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.opengl.Matrix
import android.view.Display
import android.view.Surface
import com.example.domain.HeadPose
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class HeadGesture {
  NOD_YES,
  SHAKE_NO
}

class HeadTracker(context: Context) : SensorEventListener {

  private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
  private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

  private val gameRotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
  private val rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
  private val gyroSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
  private val accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
  private val linearAccelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)

  val hasSensors: Boolean =
    gameRotationSensor != null || rotationSensor != null || gyroSensor != null || accelSensor != null

  private val _pose = MutableStateFlow(HeadPose(hasSensors = hasSensors))
  val pose: StateFlow<HeadPose> = _pose.asStateFlow()

  private val _gestures = MutableSharedFlow<HeadGesture>(extraBufferCapacity = 8)
  val gestures: SharedFlow<HeadGesture> = _gestures.asSharedFlow()

  // Gravity-locked yaw calibration & optional pitch baseline offset
  private var yawZeroDeg: Float? = null
  private var latestRawYawDeg: Float = 0f

  // Reusable scratch matrices (synchronized via sensorLock)
  private val sensorLock = Any()
  private val rawRotRowMajor = FloatArray(16)
  private val devToAndWorld = FloatArray(16)
  private val tempMat = FloatArray(16)
  private val uncalibratedHeadToGl = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
  private val yawFixMat = FloatArray(16)
  private val calibratedHeadToGl = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

  // Android World (East=+X, North=+Y, Up=+Z) -> OpenGL World (Right=+X, Up=+Y, Forward=-Z)
  private val andWorldToGlWorld = floatArrayOf(
    1f, 0f, 0f, 0f,
    0f, 0f, -1f, 0f,
    0f, 1f, 0f, 0f,
    0f, 0f, 0f, 1f
  )

  // Gyro fallback quaternion [w, x, y, z]
  private var gyroQuat = floatArrayOf(1f, 0f, 0f, 0f)
  private var lastGyroTimestampNs: Long = 0L
  private var hasGyroInit = false

  // Filtered angles for HUD/dodge/gesture detection
  private var smoothYaw = 0f
  private var smoothPitch = 0f
  private var smoothRoll = 0f

  // Linear acceleration dodge boost (physical bob/weave ducking & pull-back)
  private var accelDuckBoost = 0f
  private var accelSlipBoost = 0f
  private var accelPullBackBoost = 0f
  private var lastLinearTimestampNs: Long = 0L

  // Manual touch-drag fallback offsets (for static emulator testing)
  private var manualYawOffset = 0f
  private var manualPitchOffset = 0f

  // Gesture history buffer
  private data class PoseSample(val timeMs: Long, val yawDeg: Float, val pitchDeg: Float)
  private val history = ArrayDeque<PoseSample>(64)
  private var lastGestureTimeMs = 0L

  @Volatile
  var gestureDetectionActive: Boolean = false

  fun start() {
    val sm = sensorManager ?: return
    val rate = SensorManager.SENSOR_DELAY_GAME
    when {
      gameRotationSensor != null -> sm.registerListener(this, gameRotationSensor, rate)
      rotationSensor != null -> sm.registerListener(this, rotationSensor, rate)
      gyroSensor != null -> sm.registerListener(this, gyroSensor, rate)
      accelSensor != null -> sm.registerListener(this, accelSensor, rate)
    }
    if (linearAccelSensor != null) {
      sm.registerListener(this, linearAccelSensor, rate)
    }
  }

  fun stop() {
    sensorManager?.unregisterListener(this)
    lastGyroTimestampNs = 0L
    lastLinearTimestampNs = 0L
  }

  fun calibrateCenter() {
    synchronized(sensorLock) {
      yawZeroDeg = latestRawYawDeg
      manualYawOffset = 0f
      manualPitchOffset = 0f
      accelDuckBoost = 0f
      accelSlipBoost = 0f
      accelPullBackBoost = 0f
      history.clear()
      computeAndEmitPoseLocked(nowMs = System.currentTimeMillis(), recordGesture = false)
    }
  }

  fun addManualDragOffset(deltaYawDeg: Float, deltaPitchDeg: Float) {
    synchronized(sensorLock) {
      manualYawOffset = (manualYawOffset + deltaYawDeg).coerceIn(-65f, 65f)
      manualPitchOffset = (manualPitchOffset + deltaPitchDeg).coerceIn(-45f, 45f)
      computeAndEmitPoseLocked(nowMs = System.currentTimeMillis(), recordGesture = false)
    }
  }

  fun emitManualGesture(gesture: HeadGesture) {
    _gestures.tryEmit(gesture)
  }

  internal fun processRotationVectorForTest(values: FloatArray, timestampNs: Long) {
    handleRotationVector(values, timestampNs)
  }

  override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

  override fun onSensorChanged(event: SensorEvent) {
    when (event.sensor.type) {
      Sensor.TYPE_GAME_ROTATION_VECTOR,
      Sensor.TYPE_ROTATION_VECTOR -> handleRotationVector(event.values, event.timestamp)
      Sensor.TYPE_GYROSCOPE -> handleGyroscope(event.values, event.timestamp)
      Sensor.TYPE_ACCELEROMETER -> handleAccelFallback(event.values, event.timestamp)
      Sensor.TYPE_LINEAR_ACCELERATION -> handleLinearAcceleration(event.values, event.timestamp)
    }
  }

  private fun handleRotationVector(values: FloatArray, timestampNs: Long) {
    synchronized(sensorLock) {
      SensorManager.getRotationMatrixFromVector(rawRotRowMajor, values)
      Matrix.transposeM(devToAndWorld, 0, rawRotRowMajor, 0)
      updateMatrixFromDeviceToAndroidWorldLocked(timestampNs / 1_000_000L)
    }
  }

  private fun handleGyroscope(values: FloatArray, timestampNs: Long) {
    synchronized(sensorLock) {
      if (!hasGyroInit) {
        // Initialize upright in landscape facing North
        gyroQuat = floatArrayOf(1f, 0f, 0f, 0f)
        hasGyroInit = true
      }
      if (lastGyroTimestampNs != 0L) {
        val dt = (timestampNs - lastGyroTimestampNs) * 1e-9f
        if (dt in 0.0001f..0.2f) {
          val wx = values[0]
          val wy = values[1]
          val wz = values[2]
          val mag = sqrt(wx * wx + wy * wy + wz * wz)
          if (mag > 0.001f) {
            val halfAngle = mag * dt * 0.5f
            val s = kotlin.math.sin(halfAngle) / mag
            val dq = floatArrayOf(kotlin.math.cos(halfAngle), wx * s, wy * s, wz * s)
            gyroQuat = multiplyQuat(gyroQuat, dq)
            normalizeQuat(gyroQuat)
          }
        }
      }
      lastGyroTimestampNs = timestampNs

      // Convert gyro quaternion (relative to initial upright landscape) directly to headToGl
      val rv = floatArrayOf(gyroQuat[1], gyroQuat[2], gyroQuat[3], gyroQuat[0])
      SensorManager.getRotationMatrixFromVector(rawRotRowMajor, rv)
      Matrix.transposeM(devToAndWorld, 0, rawRotRowMajor, 0)
      val headToDev = getHeadToDeviceMatrix(getDisplayRotation())
      Matrix.multiplyMM(uncalibratedHeadToGl, 0, devToAndWorld, 0, headToDev, 0)
      extractRawAnglesAndEmitLocked(timestampNs / 1_000_000L)
    }
  }

  private fun handleAccelFallback(values: FloatArray, timestampNs: Long) {
    synchronized(sensorLock) {
      val ax = values[0]
      val ay = values[1]
      val az = values[2]
      val norm = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(0.01f)
      val nx = ax / norm
      val ny = ay / norm
      val nz = az / norm
      val (uRight, uUp, uBack) = mapVectorToUserSpace(nx, ny, nz, getDisplayRotation())
      val pitchDeg = Math.toDegrees(atan2(-uBack.toDouble(), uUp.toDouble())).toFloat()
      val rollDeg = Math.toDegrees(atan2(-uRight.toDouble(), uUp.toDouble())).toFloat()
      smoothPitch = smoothPitch * 0.75f + pitchDeg * 0.25f
      smoothRoll = smoothRoll * 0.75f + rollDeg * 0.25f
      Matrix.setIdentityM(uncalibratedHeadToGl, 0)
      Matrix.rotateM(uncalibratedHeadToGl, 0, smoothPitch, 1f, 0f, 0f)
      Matrix.rotateM(uncalibratedHeadToGl, 0, -smoothRoll, 0f, 0f, 1f)
      extractRawAnglesAndEmitLocked(timestampNs / 1_000_000L)
    }
  }

  private fun handleLinearAcceleration(values: FloatArray, timestampNs: Long) {
    val dt = if (lastLinearTimestampNs != 0L) {
      ((timestampNs - lastLinearTimestampNs) * 1e-9f).coerceIn(0.001f, 0.1f)
    } else {
      0.016f
    }
    lastLinearTimestampNs = timestampNs

    val (aRight, aUp, aBack) = mapVectorToUserSpace(
      values[0],
      values[1],
      values[2],
      getDisplayRotation()
    )

    if (abs(aUp) > 1.25f) {
      accelDuckBoost = (accelDuckBoost + aUp * dt * 1.25f).coerceIn(-0.90f, 0.45f)
    }
    if (abs(aRight) > 1.25f) {
      accelSlipBoost = (accelSlipBoost + aRight * dt * 1.25f).coerceIn(-0.90f, 0.90f)
    }
    if (aBack > 0.95f) {
      accelPullBackBoost = (accelPullBackBoost + aBack * dt * 1.45f).coerceIn(0f, 1.1f)
    }
    val decay = (1f - dt * 4.2f).coerceIn(0f, 1f)
    val pullDecay = (1f - dt * 2.4f).coerceIn(0f, 1f)
    accelDuckBoost *= decay
    accelSlipBoost *= decay
    accelPullBackBoost *= pullDecay
  }

  private fun updateMatrixFromDeviceToAndroidWorldLocked(nowMs: Long) {
    val headToDev = getHeadToDeviceMatrix(getDisplayRotation())
    Matrix.multiplyMM(tempMat, 0, andWorldToGlWorld, 0, devToAndWorld, 0)
    Matrix.multiplyMM(uncalibratedHeadToGl, 0, tempMat, 0, headToDev, 0)
    extractRawAnglesAndEmitLocked(nowMs)
  }

  private fun extractRawAnglesAndEmitLocked(nowMs: Long) {
    // Forward vector is -Column2 of headToGl
    val fx = -uncalibratedHeadToGl[8]
    val fz = -uncalibratedHeadToGl[10]
    latestRawYawDeg = Math.toDegrees(atan2(fx.toDouble(), (-fz).toDouble())).toFloat()
    if (yawZeroDeg == null) {
      yawZeroDeg = latestRawYawDeg
    }
    computeAndEmitPoseLocked(nowMs, recordGesture = true)
  }

  private fun computeAndEmitPoseLocked(nowMs: Long, recordGesture: Boolean) {
    val zeroYaw = yawZeroDeg ?: 0f
    // Apply gravity-locked horizontal yaw calibration + optional manual touch-drag offset
    Matrix.setRotateM(yawFixMat, 0, zeroYaw - manualYawOffset, 0f, 1f, 0f)
    Matrix.multiplyMM(calibratedHeadToGl, 0, yawFixMat, 0, uncalibratedHeadToGl, 0)

    if (abs(manualPitchOffset) > 0.01f) {
      Matrix.rotateM(calibratedHeadToGl, 0, manualPitchOffset, 1f, 0f, 0f)
    }

    // Extract calibrated forward, right, and up vectors in OpenGL World Space
    val fx = -calibratedHeadToGl[8]
    val fy = -calibratedHeadToGl[9]
    val fz = -calibratedHeadToGl[10]

    val rx = calibratedHeadToGl[0]
    val ry = calibratedHeadToGl[1]
    val ux = calibratedHeadToGl[4]
    val uy = calibratedHeadToGl[5]

    val yawDeg = Math.toDegrees(atan2(fx.toDouble(), (-fz).toDouble())).toFloat()
    val pitchDeg = Math.toDegrees(asin(fy.coerceIn(-1f, 1f).toDouble())).toFloat()
    // Roll: tilting head to right shoulder dips Right(+X) vector down (-ry)
    val rollDeg = Math.toDegrees(atan2((-ry).toDouble(), uy.coerceAtLeast(0.01f).toDouble())).toFloat()

    // Smooth angle copy for HUD & gesture detection (OpenGL matrix stays instant 1:1!)
    smoothYaw += (yawDeg - smoothYaw) * 0.45f
    smoothPitch += (pitchDeg - smoothPitch) * 0.45f
    smoothRoll += (rollDeg - smoothRoll) * 0.45f

    if (recordGesture) {
      recordSampleAndDetectLocked(nowMs)
    }

    // Boxing head dodge coordinates:
    // Slip Left/Right = tilting head ear-to-shoulder (roll), turning/leaning sideways (yaw), + lateral bob accel
    val slipFromRoll = smoothRoll / 19f
    val slipFromYaw = smoothYaw / 26f
    val dodgeX = (slipFromRoll * 0.78f + slipFromYaw * 0.45f + accelSlipBoost).coerceIn(-1.25f, 1.25f)

    // Duck / Bob Down = dipping chin/head down (-pitch) + downward linear bob accel
    val duckFromPitch = smoothPitch / 18f
    val dodgeY = (duckFromPitch + accelDuckBoost).coerceIn(-1.25f, 0.70f)

    // Pull Back / Layback = leaning torso/head backward (pitching slightly up + backward +Z accel)
    val leanBackFromPitch = ((smoothPitch - 4.5f) / 14f).coerceIn(0f, 1.1f)
    val pullBack = maxOf(leanBackFromPitch, accelPullBackBoost).coerceIn(0f, 1.15f)

    _pose.value = HeadPose(
      yawDeg = yawDeg,
      pitchDeg = pitchDeg,
      rollDeg = rollDeg,
      dodgeX = dodgeX,
      dodgeY = dodgeY,
      pullBack = pullBack,
      hasSensors = hasSensors,
      headToWorldMatrix = calibratedHeadToGl.copyOf()
    )
  }

  private fun recordSampleAndDetectLocked(nowMs: Long) {
    history.addLast(PoseSample(nowMs, smoothYaw, smoothPitch))
    while (history.isNotEmpty() && nowMs - history.first().timeMs > 950L) {
      history.removeFirst()
    }

    if (!gestureDetectionActive) return
    if (nowMs - lastGestureTimeMs < 750L) return
    if (history.size < 8) return

    var minYaw = Float.MAX_VALUE
    var maxYaw = -Float.MAX_VALUE
    var minPitch = Float.MAX_VALUE
    var maxPitch = -Float.MAX_VALUE

    for (s in history) {
      if (s.yawDeg < minYaw) minYaw = s.yawDeg
      if (s.yawDeg > maxYaw) maxYaw = s.yawDeg
      if (s.pitchDeg < minPitch) minPitch = s.pitchDeg
      if (s.pitchDeg > maxPitch) maxPitch = s.pitchDeg
    }

    val yawSpan = maxYaw - minYaw
    val pitchSpan = maxPitch - minPitch

    val yawReversals = countReversals(history.map { it.yawDeg }, deadzoneDeg = 3.0f)
    val pitchReversals = countReversals(history.map { it.pitchDeg }, deadzoneDeg = 2.8f)

    if (yawSpan >= 14f && yawReversals >= 2 && pitchSpan < 14f) {
      lastGestureTimeMs = nowMs
      history.clear()
      _gestures.tryEmit(HeadGesture.SHAKE_NO)
    } else if (pitchSpan >= 12f && pitchReversals >= 1 && yawSpan < 14f) {
      lastGestureTimeMs = nowMs
      history.clear()
      _gestures.tryEmit(HeadGesture.NOD_YES)
    }
  }

  private fun countReversals(values: List<Float>, deadzoneDeg: Float): Int {
    if (values.size < 4) return 0
    var reversals = 0
    var dir = 0
    var anchor = values.first()
    for (v in values) {
      val diff = v - anchor
      if (diff > deadzoneDeg) {
        if (dir == -1) reversals++
        dir = 1
        anchor = v
      } else if (diff < -deadzoneDeg) {
        if (dir == 1) reversals++
        dir = -1
        anchor = v
      }
    }
    return reversals
  }

  private fun getDisplayRotation(): Int {
    return try {
      displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_90
    } catch (_: Throwable) {
      Surface.ROTATION_90
    }
  }

  private fun getHeadToDeviceMatrix(displayRotation: Int): FloatArray {
    return when (displayRotation) {
      Surface.ROTATION_90 -> floatArrayOf(
        0f, -1f, 0f, 0f,
        1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f
      )
      Surface.ROTATION_270 -> floatArrayOf(
        0f, 1f, 0f, 0f,
        -1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f
      )
      Surface.ROTATION_180 -> floatArrayOf(
        -1f, 0f, 0f, 0f,
        0f, -1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f
      )
      else -> floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f
      )
    }
  }

  private fun mapVectorToUserSpace(
    x: Float,
    y: Float,
    z: Float,
    displayRotation: Int,
  ): Triple<Float, Float, Float> {
    return when (displayRotation) {
      Surface.ROTATION_90 -> Triple(-y, x, z)
      Surface.ROTATION_270 -> Triple(y, -x, z)
      Surface.ROTATION_180 -> Triple(-x, -y, z)
      else -> Triple(x, y, z)
    }
  }

  private fun multiplyQuat(a: FloatArray, b: FloatArray): FloatArray {
    return floatArrayOf(
      a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3],
      a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
      a[0] * b[2] - a[1] * b[3] + a[2] * b[0] + a[3] * b[1],
      a[0] * b[3] + a[1] * b[2] - a[2] * b[1] + a[3] * b[0]
    )
  }

  private fun normalizeQuat(q: FloatArray) {
    val norm = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]).coerceAtLeast(1e-6f)
    q[0] /= norm
    q[1] /= norm
    q[2] /= norm
    q[3] /= norm
  }
}

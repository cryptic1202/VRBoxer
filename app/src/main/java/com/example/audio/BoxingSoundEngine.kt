package com.example.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class BoxingSoundEngine {

  private val executor = Executors.newSingleThreadExecutor()
  @Volatile
  var enabled: Boolean = true

  private val sampleRate = 22050

  fun playBell() = playToneAsync(generateBellSamples())
  fun playWhoosh() = playToneAsync(generateWhooshSamples())
  fun playDodge(combo: Int) = playToneAsync(generateDodgeSamples(combo))
  fun playHit() = playToneAsync(generateHitSamples())
  fun playArm() = playToneAsync(generateArmSamples())
  fun playCancel() = playToneAsync(generateCancelSamples())
  fun playTick() = playToneAsync(generateTickSamples())

  fun release() {
    executor.shutdownNow()
  }

  private fun playToneAsync(samples: ShortArray) {
    if (!enabled) return
    try {
      executor.execute {
        var track: AudioTrack? = null
        try {
          val bufferBytes = samples.size * 2
          track = AudioTrack.Builder()
            .setAudioAttributes(
              AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            )
            .setAudioFormat(
              AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(bufferBytes)
            .build()

          track.write(samples, 0, samples.size)
          track.play()
          val durationMs = (samples.size * 1000L) / sampleRate + 30L
          Thread.sleep(durationMs)
        } catch (_: Throwable) {
          // Safe no-op if audio hardware unavailable (e.g. headless test)
        } finally {
          try {
            track?.stop()
            track?.release()
          } catch (_: Throwable) {
          }
        }
      }
    } catch (_: Throwable) {
    }
  }

  private fun generateBellSamples(): ShortArray {
    val count = (sampleRate * 0.45f).toInt()
    return ShortArray(count) { i ->
      val t = i.toFloat() / sampleRate
      val env = exp(-t * 7f)
      val wave = sin(2.0 * PI * 880.0 * t) * 0.5 +
        sin(2.0 * PI * 1320.0 * t) * 0.3 +
        sin(2.0 * PI * 1760.0 * t) * 0.2
      (wave * env * 18000.0).toInt().coerceIn(-32767, 32767).toShort()
    }
  }

  private fun generateWhooshSamples(): ShortArray {
    val count = (sampleRate * 0.16f).toInt()
    var last = 0f
    return ShortArray(count) { i ->
      val t = i.toFloat() / count
      val env = sin(PI * t).toFloat()
      val noise = (Random.nextFloat() * 2f - 1f)
      last = last * 0.72f + noise * 0.28f
      (last * env * 14000f).toInt().coerceIn(-32767, 32767).toShort()
    }
  }

  private fun generateDodgeSamples(combo: Int): ShortArray {
    val count = (sampleRate * 0.14f).toInt()
    val baseFreq = 460.0 + (combo.coerceAtMost(12) * 35.0)
    return ShortArray(count) { i ->
      val t = i.toFloat() / sampleRate
      val env = exp(-t * 14f)
      val freq = baseFreq + (t * 950.0)
      val wave = sin(2.0 * PI * freq * t)
      (wave * env * 14000.0).toInt().coerceIn(-32767, 32767).toShort()
    }
  }

  private fun generateHitSamples(): ShortArray {
    val count = (sampleRate * 0.22f).toInt()
    return ShortArray(count) { i ->
      val t = i.toFloat() / sampleRate
      val env = exp(-t * 14f)
      val freq = 140.0 * exp(-t * 8f) + 48.0
      val punch = sin(2.0 * PI * freq * t) * 0.75 + (Random.nextDouble() * 2.0 - 1.0) * 0.25
      (punch * env * 24000.0).toInt().coerceIn(-32767, 32767).toShort()
    }
  }

  private fun generateArmSamples(): ShortArray {
    val count = (sampleRate * 0.18f).toInt()
    return ShortArray(count) { i ->
      val t = i.toFloat() / sampleRate
      val env = exp(-t * 10f)
      val freq = if (i < count / 2) 640.0 else 960.0
      val wave = sin(2.0 * PI * freq * t)
      (wave * env * 13000.0).toInt().coerceIn(-32767, 32767).toShort()
    }
  }

  private fun generateCancelSamples(): ShortArray {
    val count = (sampleRate * 0.20f).toInt()
    return ShortArray(count) { i ->
      val t = i.toFloat() / sampleRate
      val env = exp(-t * 9f)
      val freq = if (i < count / 2) 520.0 else 330.0
      val wave = sin(2.0 * PI * freq * t)
      (wave * env * 13000.0).toInt().coerceIn(-32767, 32767).toShort()
    }
  }

  private fun generateTickSamples(): ShortArray {
    val count = (sampleRate * 0.04f).toInt()
    return ShortArray(count) { i ->
      val t = i.toFloat() / sampleRate
      val env = exp(-t * 45f)
      val wave = sin(2.0 * PI * 1100.0 * t)
      (wave * env * 7500.0).toInt().coerceIn(-32767, 32767).toShort()
    }
  }
}

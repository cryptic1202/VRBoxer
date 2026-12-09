package com.example.vr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.domain.GameScreenState
import com.example.domain.VrGazeState
import com.example.domain.VrMenuButtonSpec
import com.example.domain.VrUiState
import com.example.ui.theme.ChampionshipGold
import com.example.ui.theme.NeonCrimson
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonEmerald
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlin.math.abs

class VrTextureManager(context: Context) {

  private val russoTypeface: Typeface = try {
    ResourcesCompat.getFont(context, R.font.russo_one) ?: Typeface.DEFAULT_BOLD
  } catch (_: Throwable) {
    Typeface.DEFAULT_BOLD
  }
  private val manropeTypeface: Typeface = try {
    ResourcesCompat.getFont(context, R.font.manrope) ?: Typeface.SANS_SERIF
  } catch (_: Throwable) {
    Typeface.SANS_SERIF
  }

  private data class CachedTex(var key: String, val texId: Int)
  private val cache = HashMap<String, CachedTex>()

  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = russoTypeface
    textAlign = Paint.Align.CENTER
  }
  private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = manropeTypeface
    textAlign = Paint.Align.CENTER
  }

  fun getButtonTexture(
    btn: VrMenuButtonSpec,
    isHovered: Boolean,
    isArmed: Boolean,
    dwellProgress: Float,
  ): Int {
    val pct = if (isArmed) 100 else (dwellProgress * 40f).toInt().coerceIn(0, 40)
    val key = "${btn.id}_${btn.title}_${isHovered}_${isArmed}_$pct"
    val slot = "btn_${btn.id}"
    val existing = cache[slot]
    if (existing != null && existing.key == key) return existing.texId

    val bmp = Bitmap.createBitmap(512, 256, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val rect = RectF(10f, 10f, 502f, 246f)
    val accent = btn.accentColor.toArgb()

    // Background fill
    paint.style = Paint.Style.FILL
    paint.shader = LinearGradient(
      0f, 0f, 0f, 256f,
      if (isArmed) withAlpha(accent, 0.42f) else android.graphics.Color.argb(225, 13, 20, 42),
      if (isArmed) withAlpha(accent, 0.22f) else android.graphics.Color.argb(235, 7, 11, 24),
      Shader.TileMode.CLAMP
    )
    c.drawRoundRect(rect, 28f, 28f, paint)
    paint.shader = null

    // Glow / Border
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = if (isArmed) 10f else if (isHovered) 6f else 3f
    paint.color = if (isArmed) accent else withAlpha(accent, if (isHovered) 0.9f else 0.45f)
    c.drawRoundRect(rect, 28f, 28f, paint)

    // Top accent pill
    paint.style = Paint.Style.FILL
    paint.color = accent
    c.drawRoundRect(RectF(176f, 22f, 336f, 30f), 4f, 4f, paint)

    // Title
    titlePaint.color = if (isArmed) android.graphics.Color.WHITE else TextPrimary.toArgb()
    titlePaint.textSize = if (btn.title.length > 11) 42f else 48f
    c.drawText(btn.title, 256f, 116f, titlePaint)

    // Subtitle or Armed Gesture instruction
    val subText = when {
      isArmed -> "КИВНИ — ДА  •  ПОКАЧАЙ — ОТМЕНА"
      isHovered && dwellProgress > 0.02f -> {
        val left = ((1f - dwellProgress) * VrGazeState.DWELL_THRESHOLD_SECONDS).coerceAtLeast(0f)
        "УДЕРЖАНИЕ: ${"%.1f".format(left)} СЕК"
      }
      else -> btn.subtitle
    }
    bodyPaint.color = if (isArmed) accent else TextSecondary.toArgb()
    bodyPaint.textSize = if (isArmed) 25f else 28f
    c.drawText(subText, 256f, 176f, bodyPaint)

    // 4s Dwell progress bar at bottom
    val progress = if (isArmed) 1f else if (isHovered) dwellProgress else 0f
    if (progress > 0f) {
      paint.style = Paint.Style.FILL
      paint.color = android.graphics.Color.argb(60, 255, 255, 255)
      c.drawRoundRect(RectF(28f, 212f, 484f, 226f), 7f, 7f, paint)
      paint.color = accent
      c.drawRoundRect(RectF(28f, 212f, 28f + 456f * progress, 226f), 7f, 7f, paint)
    }

    return uploadToCache(slot, key, bmp)
  }

  fun getHeaderTexture(state: VrUiState): Int {
    val key = when (state.screen) {
      GameScreenState.MENU -> "menu_${state.bestScore}"
      GameScreenState.PAUSED -> "pause_${state.score}_${state.dodgesCount}"
      GameScreenState.GAME_OVER -> "over_${state.score}_${state.bestScore}_${state.dodgesCount}_${state.maxCombo}"
      GameScreenState.PLAYING -> "playing"
    }
    val slot = "header"
    val existing = cache[slot]
    if (existing != null && existing.key == key) return existing.texId

    val bmp = Bitmap.createBitmap(768, 220, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)

    when (state.screen) {
      GameScreenState.MENU -> {
        titlePaint.color = TextPrimary.toArgb()
        titlePaint.textSize = 72f
        c.drawText("VR BOXER", 384f, 82f, titlePaint)

        bodyPaint.color = NeonCyan.toArgb()
        bodyPaint.textSize = 27f
        c.drawText("СМОТРИ НА КНОПКУ 4 СЕК → КИВОК (ДА) / КАЧАНИЕ (НЕТ)", 384f, 134f, bodyPaint)

        if (state.bestScore > 0) {
          bodyPaint.color = ChampionshipGold.toArgb()
          bodyPaint.textSize = 28f
          c.drawText("РЕКОРД АРЕНЫ: ${state.bestScore}", 384f, 184f, bodyPaint)
        } else {
          bodyPaint.color = TextSecondary.toArgb()
          bodyPaint.textSize = 24f
          c.drawText("УКЛОНЯЙСЯ И НЫРЯЙ ГОЛОВОЙ ОТ УДАРОВ", 384f, 184f, bodyPaint)
        }
      }
      GameScreenState.PAUSED -> {
        titlePaint.color = ChampionshipGold.toArgb()
        titlePaint.textSize = 70f
        c.drawText("ПАУЗА", 384f, 92f, titlePaint)

        bodyPaint.color = TextSecondary.toArgb()
        bodyPaint.textSize = 30f
        c.drawText("СЧЁТ: ${state.score}   •   УКЛОНОВ: ${state.dodgesCount}", 384f, 155f, bodyPaint)
      }
      GameScreenState.GAME_OVER -> {
        titlePaint.color = NeonCrimson.toArgb()
        titlePaint.textSize = 66f
        c.drawText("БОЙ ОКОНЧЕН", 384f, 78f, titlePaint)

        titlePaint.color = TextPrimary.toArgb()
        titlePaint.textSize = 36f
        c.drawText("СЧЁТ: ${state.score}   •   РЕКОРД: ${state.bestScore}", 384f, 136f, titlePaint)

        bodyPaint.color = NeonEmerald.toArgb()
        bodyPaint.textSize = 28f
        c.drawText("УКЛОНОВ: ${state.dodgesCount}   •   МАКС. КОМБО: x${state.maxCombo}", 384f, 186f, bodyPaint)
      }
      GameScreenState.PLAYING -> Unit
    }

    return uploadToCache(slot, key, bmp)
  }

  fun getHudTexture(state: VrUiState): Int {
    val dxQ = (state.headPose.dodgeX * 10f).toInt()
    val dyQ = (state.headPose.dodgeY * 10f).toInt()
    val pbQ = (state.headPose.pullBack * 10f).toInt()
    val key = "${state.selectedDifficulty}_${state.hp}_${state.maxHp}_${state.score}_${state.combo}_${state.roundNumber}_${dxQ}_${dyQ}_$pbQ"
    val slot = "hud"
    val existing = cache[slot]
    if (existing != null && existing.key == key) return existing.texId

    val bmp = Bitmap.createBitmap(640, 140, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)

    // Semi-transparent pill bar
    paint.style = Paint.Style.FILL
    paint.color = android.graphics.Color.argb(175, 8, 13, 28)
    c.drawRoundRect(RectF(8f, 8f, 632f, 132f), 24f, 24f, paint)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 3f
    paint.color = withAlpha(state.selectedDifficulty.accentColor.toArgb(), 0.65f)
    c.drawRoundRect(RectF(8f, 8f, 632f, 132f), 24f, 24f, paint)

    // Left: Difficulty + HP blocks
    titlePaint.textAlign = Paint.Align.LEFT
    titlePaint.color = state.selectedDifficulty.accentColor.toArgb()
    titlePaint.textSize = 26f
    c.drawText("${state.selectedDifficulty.titleRu.uppercase()} • РАУНД ${state.roundNumber}", 28f, 48f, titlePaint)

    paint.style = Paint.Style.FILL
    for (i in 0 until state.maxHp) {
      val left = 28f + i * 40f
      paint.color = if (i < state.hp) NeonCrimson.toArgb() else android.graphics.Color.argb(70, 255, 255, 255)
      c.drawRoundRect(RectF(left, 68f, left + 32f, 94f), 6f, 6f, paint)
    }

    // Center: Live Dodge Posture Radar
    val rCx = 320f
    val rCy = 70f
    val rRad = 42f
    paint.style = Paint.Style.FILL
    paint.color = android.graphics.Color.argb(190, 12, 20, 44)
    c.drawCircle(rCx, rCy, rRad, paint)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 3f
    paint.color = withAlpha(NeonCyan.toArgb(), 0.7f)
    c.drawCircle(rCx, rCy, rRad, paint)

    val dotX = rCx + state.headPose.dodgeX.coerceIn(-1f, 1f) * 30f
    val dotY = rCy - state.headPose.dodgeY.coerceIn(-1f, 1f) * 30f
    val isPulledBack = state.headPose.pullBack >= 0.42f
    val isDodging = abs(state.headPose.dodgeX) > 0.30f || state.headPose.dodgeY < -0.28f || isPulledBack
    paint.style = Paint.Style.FILL
    paint.color = when {
      isPulledBack -> ChampionshipGold.toArgb()
      isDodging -> NeonEmerald.toArgb()
      else -> NeonCyan.toArgb()
    }
    val dotR = if (isPulledBack) 7f else 10f
    c.drawCircle(dotX, dotY, dotR, paint)

    // Right: Score & Combo
    titlePaint.textAlign = Paint.Align.RIGHT
    titlePaint.color = TextPrimary.toArgb()
    titlePaint.textSize = 40f
    c.drawText("${state.score}", 610f, 60f, titlePaint)

    if (state.combo > 1) {
      titlePaint.color = ChampionshipGold.toArgb()
      titlePaint.textSize = 26f
      c.drawText("КОМБО x${state.combo}", 610f, 104f, titlePaint)
    } else {
      bodyPaint.textAlign = Paint.Align.RIGHT
      bodyPaint.color = TextSecondary.toArgb()
      bodyPaint.textSize = 22f
      c.drawText("УКЛОНОВ: ${state.dodgesCount}", 610f, 104f, bodyPaint)
      bodyPaint.textAlign = Paint.Align.CENTER
    }
    titlePaint.textAlign = Paint.Align.CENTER

    return uploadToCache(slot, key, bmp)
  }

  fun getReticleTexture(gaze: VrGazeState): Int {
    val isArmed = gaze.armedButton != null
    val isHovered = gaze.hoveredButton != null
    val pct = if (isArmed) 100 else (gaze.dwellProgress * 40f).toInt().coerceIn(0, 40)
    val key = "${isArmed}_${isHovered}_$pct"
    val slot = "reticle"
    val existing = cache[slot]
    if (existing != null && existing.key == key) return existing.texId

    val bmp = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = 96f
    val cy = 96f
    val color = when {
      isArmed -> NeonEmerald.toArgb()
      isHovered -> NeonCyan.toArgb()
      else -> android.graphics.Color.argb(215, 255, 255, 255)
    }

    paint.style = Paint.Style.FILL
    paint.color = color
    c.drawCircle(cx, cy, if (isHovered || isArmed) 11f else 9f, paint)

    if (isHovered || isArmed) {
      val r = 64f
      paint.style = Paint.Style.STROKE
      paint.strokeWidth = 9f
      paint.color = android.graphics.Color.argb(75, 255, 255, 255)
      c.drawCircle(cx, cy, r, paint)

      paint.color = color
      paint.strokeCap = Paint.Cap.ROUND
      val sweep = if (isArmed) 360f else 360f * gaze.dwellProgress
      c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, sweep, false, paint)
      paint.strokeCap = Paint.Cap.BUTT
    }

    return uploadToCache(slot, key, bmp)
  }

  fun getBannerTexture(text: String, color: Color): Int {
    val key = "${text}_${color.toArgb()}"
    val slot = "banner"
    val existing = cache[slot]
    if (existing != null && existing.key == key) return existing.texId

    val bmp = Bitmap.createBitmap(768, 96, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val argb = color.toArgb()

    paint.style = Paint.Style.FILL
    paint.color = android.graphics.Color.argb(215, 8, 12, 26)
    c.drawRoundRect(RectF(8f, 8f, 760f, 88f), 26f, 26f, paint)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 4f
    paint.color = argb
    c.drawRoundRect(RectF(8f, 8f, 760f, 88f), 26f, 26f, paint)

    titlePaint.color = argb
    titlePaint.textSize = 28f
    c.drawText(text, 384f, 58f, titlePaint)

    return uploadToCache(slot, key, bmp)
  }

  fun getLabelTexture(slot: String, text: String, color: Color): Int {
    val key = "${text}_${color.toArgb()}"
    val existing = cache[slot]
    if (existing != null && existing.key == key) return existing.texId

    val bmp = Bitmap.createBitmap(384, 96, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    titlePaint.color = color.toArgb()
    titlePaint.textSize = 40f
    c.drawText(text, 192f, 62f, titlePaint)

    return uploadToCache(slot, key, bmp)
  }

  fun getVignetteTexture(): Int {
    val slot = "vignette"
    val existing = cache[slot]
    if (existing != null) return existing.texId

    val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    paint.style = Paint.Style.FILL
    paint.shader = RadialGradient(
      256f, 256f, 290f,
      intArrayOf(
        android.graphics.Color.TRANSPARENT,
        android.graphics.Color.TRANSPARENT,
        android.graphics.Color.argb(180, 0, 0, 0),
        android.graphics.Color.argb(255, 0, 0, 0)
      ),
      floatArrayOf(0f, 0.65f, 0.88f, 1f),
      Shader.TileMode.CLAMP
    )
    c.drawRect(0f, 0f, 512f, 512f, paint)
    paint.shader = null
    return uploadToCache(slot, "v1", bmp)
  }

  fun getSolidOverlayTexture(): Int {
    val slot = "solid"
    val existing = cache[slot]
    if (existing != null) return existing.texId

    val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
    bmp.eraseColor(android.graphics.Color.WHITE)
    return uploadToCache(slot, "white", bmp)
  }

  fun clearAll() {
    val ids = cache.values.map { it.texId }.toIntArray()
    if (ids.isNotEmpty()) {
      GLES20.glDeleteTextures(ids.size, ids, 0)
    }
    cache.clear()
  }

  private fun uploadToCache(slot: String, key: String, bmp: Bitmap): Int {
    val existing = cache[slot]
    val texId = if (existing != null) {
      existing.key = key
      existing.texId
    } else {
      val arr = IntArray(1)
      GLES20.glGenTextures(1, arr, 0)
      cache[slot] = CachedTex(key, arr[0])
      arr[0]
    }
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
    bmp.recycle()
    return texId
  }

  private fun withAlpha(argb: Int, alpha: Float): Int {
    val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
    return android.graphics.Color.argb(
      a,
      android.graphics.Color.red(argb),
      android.graphics.Color.green(argb),
      android.graphics.Color.blue(argb)
    )
  }
}

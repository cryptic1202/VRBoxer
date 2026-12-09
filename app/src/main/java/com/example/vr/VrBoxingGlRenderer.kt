package com.example.vr

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import androidx.compose.ui.graphics.Color
import com.example.domain.ActivePunch
import com.example.domain.GameScreenState
import com.example.domain.PunchHand
import com.example.domain.PunchPhase
import com.example.domain.PunchType
import com.example.domain.VrUiState
import com.example.ui.theme.ChampionshipGold
import com.example.ui.theme.NeonCrimson
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.WarningAmber
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

class VrBoxingGlRenderer(
  private val context: Context,
  private val stateProvider: () -> VrUiState,
) : GLSurfaceView.Renderer {

  private lateinit var litProgram: LitMeshProgram
  private lateinit var quadProgram: TexturedQuadProgram
  private lateinit var sphereMesh: LitMesh
  private lateinit var cylinderMesh: LitMesh
  private lateinit var boxMesh: LitMesh
  private lateinit var quadMesh: TexturedMesh
  private lateinit var textures: VrTextureManager

  private var viewWidth = 1
  private var viewHeight = 1
  private var startTimeNs = System.nanoTime()

  // Reusable GL matrices
  private val projMatrix = FloatArray(16)
  private val orthoMatrix = FloatArray(16)
  private val viewMatrix = FloatArray(16)
  private val headRotInv = FloatArray(16)
  private val eyeShiftMat = FloatArray(16)
  private val tempView = FloatArray(16)
  private val modelMatrix = FloatArray(16)
  private val mvpMatrix = FloatArray(16)

  private val ipdHalfMeters = 0.032f

  override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
    GLES20.glClearColor(0.02f, 0.03f, 0.07f, 1f)
    GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    GLES20.glEnable(GLES20.GL_BLEND)
    GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

    litProgram = LitMeshProgram()
    quadProgram = TexturedQuadProgram()
    sphereMesh = VrGeometry.createSphereMesh(stacks = 12, slices = 18)
    cylinderMesh = VrGeometry.createCylinderMesh(slices = 14)
    boxMesh = VrGeometry.createBoxMesh()
    quadMesh = VrGeometry.createTexturedQuadMesh()
    textures = VrTextureManager(context)
    startTimeNs = System.nanoTime()
  }

  override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
    viewWidth = width.coerceAtLeast(2)
    viewHeight = height.coerceAtLeast(1)
    Matrix.orthoM(orthoMatrix, 0, -1f, 1f, -1f, 1f, -1f, 1f)
  }

  override fun onDrawFrame(gl: GL10?) {
    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

    val state = stateProvider()
    val elapsed = (System.nanoTime() - startTimeNs) * 1e-9f
    val eyeW = (viewWidth / 2).coerceAtLeast(1)
    val aspect = eyeW.toFloat() / viewHeight.toFloat()
    Matrix.perspectiveM(projMatrix, 0, 78f, aspect, 0.06f, 65f)

    // Left Eye Viewport
    GLES20.glViewport(0, 0, eyeW, viewHeight)
    renderEye(eyeOffset = -ipdHalfMeters, state = state, time = elapsed)

    // Right Eye Viewport
    GLES20.glViewport(eyeW, 0, viewWidth - eyeW, viewHeight)
    renderEye(eyeOffset = +ipdHalfMeters, state = state, time = elapsed)

    // Subtle center optical divider between eyes
    GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
    GLES20.glScissor((eyeW - 2).coerceAtLeast(0), 0, 4, viewHeight)
    GLES20.glClearColor(0.09f, 0.13f, 0.25f, 1f)
    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
    GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
    GLES20.glClearColor(0.02f, 0.03f, 0.07f, 1f)
  }

  private fun renderEye(eyeOffset: Float, state: VrUiState, time: Float) {
    val pose = state.headPose
    val shakeX = if (state.cameraShake > 0.01f) sin(time * 55f) * state.cameraShake * 0.045f else 0f
    val shakeY = if (state.cameraShake > 0.01f) cos(time * 48f) * state.cameraShake * 0.035f else 0f

    // Physical head dodge displacement in 3D world space (meters)
    val camDodgeX = pose.dodgeX * 0.36f + shakeX
    val camDodgeY = pose.dodgeY * 0.34f + shakeY
    val camDodgeZ = pose.pullBack * 0.28f

    // View matrix: T(-eyeOffset) * headToWorld^T * T(-camDodgeX, -camDodgeY, -camDodgeZ)
    Matrix.transposeM(headRotInv, 0, pose.headToWorldMatrix, 0)
    Matrix.setIdentityM(eyeShiftMat, 0)
    Matrix.translateM(eyeShiftMat, 0, -eyeOffset, 0f, 0f)
    Matrix.multiplyMM(tempView, 0, eyeShiftMat, 0, headRotInv, 0)
    Matrix.translateM(viewMatrix, 0, tempView, 0, -camDodgeX, -camDodgeY, -camDodgeZ)

    // 1. 3D Arena & Boxing Ring (360 degrees around player)
    GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    GLES20.glUseProgram(litProgram.programId)
    GLES20.glUniform3f(litProgram.uLightDir, 0.35f, 0.85f, 0.45f)

    drawArenaAndRing3D(state, time)

    // 2. 3D Opponent Boxer & Incoming 3D Punches
    drawOpponentBoxer3D(state, time, isMenuSilhouette = state.screen == GameScreenState.MENU)
    if (state.screen == GameScreenState.PLAYING || state.screen == GameScreenState.PAUSED) {
      for (punch in state.activePunches) {
        drawActivePunch3D(punch, time)
      }
    }

    // 3. First-Person 3D Player Guard Gloves (locked near lower chest/chin)
    if (state.screen == GameScreenState.PLAYING) {
      drawPlayerGuardGloves3D(state, eyeOffset)
    }

    // 4. 3D Curved Holographic VR Menu, HUD, Popups & Reticle
    GLES20.glDepthMask(false)
    GLES20.glUseProgram(quadProgram.programId)
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    GLES20.glUniform1i(quadProgram.uTexture, 0)

    if (state.screen != GameScreenState.PLAYING) {
      drawHeaderBillboard(state)
    }

    // Active VR gaze buttons placed at true spherical angles in 3D space
    for (btn in state.activeButtons) {
      val isArmed = state.gaze.armedButton == btn.id
      val isHovered = state.gaze.hoveredButton == btn.id
      val depth = if (isArmed) 2.08f else 2.32f
      val scaleBoost = if (isArmed) 1.11f + sin(time * 7f) * 0.02f else if (isHovered) 1.04f else 1.0f
      val w = 2f * depth * tan(Math.toRadians(btn.halfWidthDeg.toDouble()).toFloat()) * 0.92f * scaleBoost
      val h = 2f * depth * tan(Math.toRadians(btn.halfHeightDeg.toDouble()).toFloat()) * 0.92f * scaleBoost

      val texId = textures.getButtonTexture(
        btn = btn,
        isHovered = isHovered,
        isArmed = isArmed,
        dwellProgress = if (isHovered) state.gaze.dwellProgress else 0f
      )
      drawWorldBillboardAtAngle(
        yawDeg = btn.yawCenterDeg,
        pitchDeg = btn.pitchCenterDeg,
        distance = depth,
        width = w,
        height = h,
        texId = texId
      )
    }

    // Floating combat popups & punch dodge hints
    if (state.screen == GameScreenState.PLAYING) {
      for (punch in state.activePunches) {
        if (punch.phase == PunchPhase.WINDUP || punch.phaseProgress < 0.65f) {
          val texId = textures.getLabelTexture(
            slot = "hint_${punch.type.name}",
            text = punch.type.dodgeHintRu,
            color = if (punch.phase == PunchPhase.WINDUP) WarningAmber else NeonCrimson
          )
          drawWorldBillboardAtXYZ(
            wx = punch.targetX,
            wy = punch.targetY + 0.24f,
            wz = -0.95f,
            width = 0.56f,
            height = 0.14f,
            texId = texId
          )
        }
      }

      for (popup in state.popups) {
        val texId = textures.getLabelTexture(
          slot = "pop_${popup.id}",
          text = popup.text,
          color = popup.color
        )
        drawWorldBillboardAtXYZ(
          wx = popup.worldX,
          wy = popup.worldY,
          wz = -1.45f,
          width = 0.78f,
          height = 0.20f,
          texId = texId,
          alpha = popup.life.coerceIn(0f, 1f)
        )
      }

      // Head-tracked top HUD bar (HP, Score, Combo, Dodge Radar)
      drawHeadLockedQuad(
        x = 0f,
        y = 0.56f,
        z = -1.65f,
        width = 1.25f,
        height = 0.27f,
        eyeOffset = eyeOffset,
        texId = textures.getHudTexture(state)
      )
    }

    // Gesture confirmation/cancel banner
    val banner = state.gaze.gestureBanner
    if (banner != null && state.gaze.gestureBannerLife > 0f) {
      val alpha = (state.gaze.gestureBannerLife * 1.4f).coerceIn(0f, 1f)
      drawHeadLockedQuad(
        x = 0f,
        y = -0.58f,
        z = -1.65f,
        width = 1.38f,
        height = 0.17f,
        eyeOffset = eyeOffset,
        texId = textures.getBannerTexture(banner, state.gaze.gestureBannerColor),
        alpha = alpha
      )
    }

    // 3D Gaze Reticle placed at exact button plane depth so both eyes fuse effortlessly!
    val showReticle = state.screen != GameScreenState.PLAYING ||
      state.gaze.hoveredButton != null ||
      state.gaze.armedButton != null
    if (showReticle) {
      val reticleDist = if (state.gaze.armedButton != null) 2.02f else 2.24f
      drawHeadLockedQuad(
        x = 0f,
        y = 0f,
        z = -reticleDist,
        width = 0.14f,
        height = 0.14f,
        eyeOffset = eyeOffset,
        texId = textures.getReticleTexture(state.gaze)
      )
    }

    // Screen-space Hit/Dodge Flash + VR Optical Lens Vignette
    GLES20.glDisable(GLES20.GL_DEPTH_TEST)
    if (state.hitFlashAlpha > 0.01f) {
      drawScreenOverlay(
        texId = textures.getSolidOverlayTexture(),
        r = 1f, g = 0.12f, b = 0.25f,
        a = state.hitFlashAlpha * 0.42f
      )
    }
    if (state.dodgeFlashAlpha > 0.01f) {
      drawScreenOverlay(
        texId = textures.getSolidOverlayTexture(),
        r = 0f, g = 0.90f, b = 1f,
        a = state.dodgeFlashAlpha * 0.18f
      )
    }
    drawScreenOverlay(
      texId = textures.getVignetteTexture(),
      r = 1f, g = 1f, b = 1f, a = 0.92f
    )

    GLES20.glDepthMask(true)
    GLES20.glEnable(GLES20.GL_DEPTH_TEST)
  }

  private fun drawArenaAndRing3D(state: VrUiState, time: Float) {
    val floorY = -1.25f
    val ringHalf = 2.35f

    // Ring canvas floor
    drawLitBox(
      x = 0f, y = floorY - 0.08f, z = 0f,
      sx = ringHalf * 2f, sy = 0.14f, sz = ringHalf * 2f,
      r = 0.07f, g = 0.11f, b = 0.24f, a = 1f,
      ambient = 0.55f, emissive = 0.05f
    )

    // Glowing mat grid stripes
    val accent = state.selectedDifficulty.accentColor
    for (i in -2..2) {
      val pos = i * 0.95f
      val isEdge = abs(i) == 2
      drawLitBox(
        x = pos, y = floorY + 0.005f, z = 0f,
        sx = if (isEdge) 0.04f else 0.015f, sy = 0.01f, sz = ringHalf * 1.96f,
        r = if (isEdge) accent.red else 0f,
        g = if (isEdge) accent.green else 0.8f,
        b = if (isEdge) accent.blue else 1f,
        a = if (isEdge) 0.75f else 0.25f,
        ambient = 1f, emissive = 0.5f
      )
      drawLitBox(
        x = 0f, y = floorY + 0.005f, z = pos,
        sx = ringHalf * 1.96f, sy = 0.01f, sz = if (isEdge) 0.04f else 0.015f,
        r = if (isEdge) accent.red else 0f,
        g = if (isEdge) accent.green else 0.8f,
        b = if (isEdge) accent.blue else 1f,
        a = if (isEdge) 0.75f else 0.25f,
        ambient = 1f, emissive = 0.5f
      )
    }

    // 4 Corner Turnbuckle Pillars
    val corners = listOf(
      Pair(-ringHalf, -ringHalf),
      Pair(ringHalf, -ringHalf),
      Pair(-ringHalf, ringHalf),
      Pair(ringHalf, ringHalf)
    )
    corners.forEachIndexed { idx, (cx, cz) ->
      val isBlueCorner = idx % 2 == 0
      drawLitCylinder(
        x = cx, y = -0.35f, z = cz,
        radius = 0.09f, height = 1.8f,
        r = if (isBlueCorner) 0.0f else 0.95f,
        g = if (isBlueCorner) 0.75f else 0.16f,
        b = if (isBlueCorner) 1.0f else 0.30f,
        a = 1f, ambient = 0.45f, emissive = 0.25f
      )
    }

    // 4 Sides x 3 Tiers of 3D Ring Ropes (full 360 degree ring!)
    val ropeHeights = listOf(-0.72f, -0.26f, 0.20f)
    ropeHeights.forEachIndexed { tier, ry ->
      val rCol = when (tier) {
        0 -> floatArrayOf(0f, 0.85f, 1f)
        1 -> floatArrayOf(0.92f, 0.95f, 1f)
        else -> floatArrayOf(1f, 0.18f, 0.33f)
      }
      // Front & Back ropes
      drawLitBox(0f, ry, -ringHalf, ringHalf * 2f, 0.035f, 0.035f, rCol[0], rCol[1], rCol[2], 0.9f, 0.7f, 0.4f)
      drawLitBox(0f, ry, ringHalf, ringHalf * 2f, 0.035f, 0.035f, rCol[0], rCol[1], rCol[2], 0.9f, 0.7f, 0.4f)
      // Left & Right ropes
      drawLitBox(-ringHalf, ry, 0f, 0.035f, 0.035f, ringHalf * 2f, rCol[0], rCol[1], rCol[2], 0.9f, 0.7f, 0.4f)
      drawLitBox(ringHalf, ry, 0f, 0.035f, 0.035f, ringHalf * 2f, rCol[0], rCol[1], rCol[2], 0.9f, 0.7f, 0.4f)
    }

    // Overhead Arena Lighting Rig (Octagon/Square Truss above player)
    val rigY = 2.65f
    drawLitBox(0f, rigY, -2.5f, 5.2f, 0.12f, 0.12f, 0.25f, 0.32f, 0.55f, 1f, 0.6f, 0.2f)
    drawLitBox(0f, rigY, 2.5f, 5.2f, 0.12f, 0.12f, 0.25f, 0.32f, 0.55f, 1f, 0.6f, 0.2f)
    drawLitBox(-2.5f, rigY, 0f, 0.12f, 0.12f, 5.2f, 0.25f, 0.32f, 0.55f, 1f, 0.6f, 0.2f)
    drawLitBox(2.5f, rigY, 0f, 0.12f, 0.12f, 5.2f, 0.25f, 0.32f, 0.55f, 1f, 0.6f, 0.2f)

    // Animated stadium light orbs on the overhead rig
    for (i in -2..2) {
      val pulse = 0.5f + 0.5f * sin(time * 2.5f + i)
      drawLitSphere(
        x = i * 1.1f, y = rigY - 0.12f, z = -2.45f,
        sx = 0.11f, sy = 0.11f, sz = 0.11f,
        r = accent.red, g = accent.green, b = accent.blue, a = 0.85f,
        ambient = 1f, emissive = 0.6f + pulse * 0.4f
      )
    }
  }

  private fun drawOpponentBoxer3D(state: VrUiState, time: Float, isMenuSilhouette: Boolean) {
    val oppZ = -1.78f
    val bobX = sin(state.opponentBobPhase) * 0.12f
    val bobY = abs(cos(state.opponentBobPhase * 1.35f)) * 0.05f - 0.05f
    val alpha = if (isMenuSilhouette) 0.42f else 1.0f

    // Legs
    drawLitCylinder(bobX * 0.5f - 0.18f, -0.82f, oppZ + 0.05f, 0.09f, 0.78f, 0.15f, 0.21f, 0.38f, alpha, 0.35f, 0.05f)
    drawLitCylinder(bobX * 0.5f + 0.18f, -0.82f, oppZ - 0.08f, 0.09f, 0.78f, 0.14f, 0.19f, 0.35f, alpha, 0.35f, 0.05f)

    // Trunks & Championship Belt
    drawLitBox(bobX * 0.7f, -0.44f, oppZ, 0.44f, 0.24f, 0.26f, 0.12f, 0.16f, 0.32f, alpha, 0.4f, 0.08f)
    drawLitBox(bobX * 0.7f, -0.34f, oppZ, 0.46f, 0.06f, 0.28f, 1f, 0.78f, 0.34f, alpha, 0.65f, 0.35f)

    // Sculpted Armored Torso
    drawLitCylinder(bobX, -0.04f + bobY, oppZ, 0.25f, 0.56f, 0.20f, 0.27f, 0.48f, alpha, 0.42f, 0.10f)

    // Shoulders
    drawLitSphere(bobX - 0.30f, 0.18f + bobY, oppZ, 0.12f, 0.11f, 0.12f, 0.26f, 0.34f, 0.58f, alpha, 0.4f, 0.1f)
    drawLitSphere(bobX + 0.30f, 0.18f + bobY, oppZ, 0.12f, 0.11f, 0.12f, 0.26f, 0.34f, 0.58f, alpha, 0.4f, 0.1f)

    // Head & Cyber Headgear
    drawLitSphere(bobX * 1.1f, 0.42f + bobY, oppZ + 0.04f, 0.145f, 0.165f, 0.155f, 0.22f, 0.29f, 0.52f, alpha, 0.42f, 0.12f)
    // Glowing Visor Eyes
    val visorGold = state.opponentHitRecoil > 0.1f
    drawLitBox(
      x = bobX * 1.1f, y = 0.44f + bobY, z = oppZ + 0.18f,
      sx = 0.21f, sy = 0.045f, sz = 0.05f,
      r = if (visorGold) 1f else 1f,
      g = if (visorGold) 0.78f else 0.16f,
      b = if (visorGold) 0.34f else 0.33f,
      a = alpha, ambient = 1f, emissive = 0.8f
    )

    // Idle guard gloves when hand isn't throwing
    val activeLeft = state.activePunches.firstOrNull { it.type.hand == PunchHand.LEFT }
    val activeRight = state.activePunches.firstOrNull { it.type.hand == PunchHand.RIGHT }

    if (activeLeft == null || isMenuSilhouette) {
      val gx = bobX - 0.22f
      val gy = 0.18f + bobY + sin(time * 4f) * 0.025f
      val gz = oppZ + 0.32f
      drawArmConnector(bobX - 0.30f, 0.18f + bobY, oppZ, gx, gy, gz, alpha)
      drawBoxingGlove3D(gx, gy, gz, scale = 0.115f, r = 1f, g = 0.18f, b = 0.33f, alpha = alpha, emissive = 0.15f)
    }

    if (activeRight == null || isMenuSilhouette) {
      val gx = bobX + 0.22f
      val gy = 0.18f + bobY + cos(time * 4f) * 0.025f
      val gz = oppZ + 0.32f
      drawArmConnector(bobX + 0.30f, 0.18f + bobY, oppZ, gx, gy, gz, alpha)
      drawBoxingGlove3D(gx, gy, gz, scale = 0.115f, r = 1f, g = 0.18f, b = 0.33f, alpha = alpha, emissive = 0.15f)
    }
  }

  private fun drawActivePunch3D(punch: ActivePunch, time: Float) {
    val startZ = -1.48f
    val impactZ = if (punch.extraReach) 0.04f else -0.18f

    // Curved 3D trajectory preview spheres during windup & early strike
    if (punch.phase == PunchPhase.WINDUP || punch.phaseProgress < 0.72f) {
      val isWindup = punch.phase == PunchPhase.WINDUP
      val r = if (isWindup) 1f else 1f
      val g = if (isWindup) 0.58f else 0.18f
      val b = if (isWindup) 0.05f else 0.33f
      for (i in 1..6) {
        val t = i / 6f
        val arc = sin(t * PI).toFloat()
        val px = punch.startX * (1f - t) + punch.targetX * t + punch.arcBendX * arc
        val py = punch.startY * (1f - t) + punch.targetY * t + punch.arcBendY * arc
        val pz = startZ * (1f - t) + impactZ * t
        drawLitSphere(
          x = px, y = py, z = pz,
          sx = 0.026f, sy = 0.026f, sz = 0.026f,
          r = r, g = g, b = b,
          a = if (isWindup) 0.45f + punch.phaseProgress * 0.4f else 0.35f,
          ambient = 1f, emissive = 0.8f
        )
      }
    }

    // Current 3D Glove Position
    val (gx, gy, gz) = when (punch.phase) {
      PunchPhase.WINDUP -> {
        val pull = sin(punch.phaseProgress * PI * 0.5).toFloat()
        val wx = punch.startX + (if (punch.type.hand == PunchHand.LEFT) -0.18f else 0.18f) * pull
        val wy = punch.startY + (if (punch.type == PunchType.UPPERCUT) -0.14f else 0.06f) * pull
        val wz = startZ - pull * 0.25f
        Triple(wx, wy, wz)
      }
      PunchPhase.STRIKING -> {
        val t = punch.phaseProgress.coerceIn(0f, 1f)
        val arc = sin(t * PI).toFloat()
        val wx = punch.startX * (1f - t) + punch.targetX * t + punch.arcBendX * arc
        val wy = punch.startY * (1f - t) + punch.targetY * t + punch.arcBendY * arc
        val wz = startZ * (1f - t) + impactZ * t

        // Afterimage trail spheres
        for (trail in 1..3) {
          val tt = (t - trail * 0.08f).coerceAtLeast(0f)
          val tArc = sin(tt * PI).toFloat()
          val tx = punch.startX * (1f - tt) + punch.targetX * tt + punch.arcBendX * tArc
          val ty = punch.startY * (1f - tt) + punch.targetY * tt + punch.arcBendY * tArc
          val tz = startZ * (1f - tt) + impactZ * tt
          drawLitSphere(
            x = tx, y = ty, z = tz,
            sx = 0.10f, sy = 0.10f, sz = 0.10f,
            r = 1f, g = 0.2f, b = 0.35f,
            a = 0.24f / trail, ambient = 1f, emissive = 0.7f
          )
        }
        Triple(wx, wy, wz)
      }
      PunchPhase.RESOLVED -> Triple(punch.targetX, punch.targetY, impactZ)
    }

    val shoulderX = if (punch.type.hand == PunchHand.LEFT) -0.30f else 0.30f
    drawArmConnector(shoulderX, 0.15f, -1.78f, gx, gy, gz, 1f)

    val chargeGlow = if (punch.phase == PunchPhase.WINDUP) {
      0.35f + sin(time * 18f) * 0.15f + punch.phaseProgress * 0.35f
    } else {
      0.28f
    }
    drawBoxingGlove3D(
      x = gx, y = gy, z = gz,
      scale = 0.125f,
      r = 1f, g = if (punch.phase == PunchPhase.WINDUP) 0.42f else 0.16f, b = 0.30f,
      alpha = 1f, emissive = chargeGlow
    )
  }

  private fun drawBoxingGlove3D(
    x: Float, y: Float, z: Float,
    scale: Float,
    r: Float, g: Float, b: Float,
    alpha: Float, emissive: Float,
  ) {
    // Main padded glove sphere
    drawLitSphere(x, y, z, scale, scale * 0.92f, scale * 1.15f, r, g, b, alpha, 0.35f, emissive)
    // Wrist cuff
    drawLitCylinder(x, y - scale * 0.55f, z - scale * 0.45f, scale * 0.62f, scale * 0.55f, 0.92f, 0.94f, 0.98f, alpha, 0.5f, 0.1f)
  }

  private fun drawArmConnector(
    x1: Float, y1: Float, z1: Float,
    x2: Float, y2: Float, z2: Float,
    alpha: Float,
  ) {
    val steps = 3
    for (i in 1..steps) {
      val f = i / (steps + 1f)
      drawLitSphere(
        x = x1 + (x2 - x1) * f,
        y = y1 + (y2 - y1) * f,
        z = z1 + (z2 - z1) * f,
        sx = 0.065f, sy = 0.065f, sz = 0.065f,
        r = 0.22f, g = 0.28f, b = 0.48f, a = alpha,
        ambient = 0.4f, emissive = 0.05f
      )
    }
  }

  private fun drawPlayerGuardGloves3D(state: VrUiState, eyeOffset: Float) {
    val accent = state.selectedDifficulty.accentColor
    val dx = state.headPose.dodgeX * 0.16f
    val dy = state.headPose.dodgeY * 0.14f

    for (side in listOf(-1f, 1f)) {
      Matrix.setIdentityM(modelMatrix, 0)
      Matrix.translateM(modelMatrix, 0, side * 0.22f + dx - eyeOffset, -0.28f + dy, -0.44f)
      Matrix.scaleM(modelMatrix, 0, 0.085f, 0.085f, 0.095f)
      Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, modelMatrix, 0)
      GLES20.glUniformMatrix4fv(litProgram.uMvpMatrix, 1, false, mvpMatrix, 0)
      GLES20.glUniformMatrix4fv(litProgram.uModelMatrix, 1, false, modelMatrix, 0)
      GLES20.glUniform4f(litProgram.uColor, accent.red, accent.green, accent.blue, 0.58f)
      GLES20.glUniform1f(litProgram.uAmbient, 0.5f)
      GLES20.glUniform1f(litProgram.uEmissive, 0.25f)
      sphereMesh.draw(litProgram)
    }
  }

  private fun drawHeaderBillboard(state: VrUiState) {
    val texId = textures.getHeaderTexture(state)
    drawWorldBillboardAtAngle(
      yawDeg = 0f,
      pitchDeg = 17.5f,
      distance = 2.34f,
      width = 1.95f,
      height = 0.56f,
      texId = texId
    )
  }

  private fun drawWorldBillboardAtAngle(
    yawDeg: Float,
    pitchDeg: Float,
    distance: Float,
    width: Float,
    height: Float,
    texId: Int,
    alpha: Float = 1f,
  ) {
    Matrix.setIdentityM(modelMatrix, 0)
    Matrix.rotateM(modelMatrix, 0, -yawDeg, 0f, 1f, 0f)
    Matrix.rotateM(modelMatrix, 0, pitchDeg, 1f, 0f, 0f)
    Matrix.translateM(modelMatrix, 0, 0f, 0f, -distance)
    Matrix.scaleM(modelMatrix, 0, width, height, 1f)
    drawTexturedModel(modelMatrix, texId, alpha)
  }

  private fun drawWorldBillboardAtXYZ(
    wx: Float, wy: Float, wz: Float,
    width: Float, height: Float,
    texId: Int,
    alpha: Float = 1f,
  ) {
    Matrix.setIdentityM(modelMatrix, 0)
    Matrix.translateM(modelMatrix, 0, wx, wy, wz)
    Matrix.scaleM(modelMatrix, 0, width, height, 1f)
    drawTexturedModel(modelMatrix, texId, alpha)
  }

  private fun drawHeadLockedQuad(
    x: Float, y: Float, z: Float,
    width: Float, height: Float,
    eyeOffset: Float,
    texId: Int,
    alpha: Float = 1f,
  ) {
    Matrix.setIdentityM(modelMatrix, 0)
    Matrix.translateM(modelMatrix, 0, x - eyeOffset, y, z)
    Matrix.scaleM(modelMatrix, 0, width, height, 1f)
    Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, modelMatrix, 0)
    GLES20.glUniformMatrix4fv(quadProgram.uMvpMatrix, 1, false, mvpMatrix, 0)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
    GLES20.glUniform4f(quadProgram.uTint, 1f, 1f, 1f, alpha)
    quadMesh.draw(quadProgram)
  }

  private fun drawScreenOverlay(texId: Int, r: Float, g: Float, b: Float, a: Float) {
    Matrix.setIdentityM(modelMatrix, 0)
    Matrix.scaleM(modelMatrix, 0, 2f, 2f, 1f)
    Matrix.multiplyMM(mvpMatrix, 0, orthoMatrix, 0, modelMatrix, 0)
    GLES20.glUniformMatrix4fv(quadProgram.uMvpMatrix, 1, false, mvpMatrix, 0)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
    GLES20.glUniform4f(quadProgram.uTint, r, g, b, a)
    quadMesh.draw(quadProgram)
  }

  private fun drawTexturedModel(model: FloatArray, texId: Int, alpha: Float) {
    Matrix.multiplyMM(tempView, 0, viewMatrix, 0, model, 0)
    Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, tempView, 0)
    GLES20.glUniformMatrix4fv(quadProgram.uMvpMatrix, 1, false, mvpMatrix, 0)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
    GLES20.glUniform4f(quadProgram.uTint, 1f, 1f, 1f, alpha)
    quadMesh.draw(quadProgram)
  }

  private fun drawLitSphere(
    x: Float, y: Float, z: Float,
    sx: Float, sy: Float, sz: Float,
    r: Float, g: Float, b: Float, a: Float,
    ambient: Float, emissive: Float,
  ) {
    Matrix.setIdentityM(modelMatrix, 0)
    Matrix.translateM(modelMatrix, 0, x, y, z)
    Matrix.scaleM(modelMatrix, 0, sx, sy, sz)
    drawLit(sphereMesh, r, g, b, a, ambient, emissive)
  }

  private fun drawLitCylinder(
    x: Float, y: Float, z: Float,
    radius: Float, height: Float,
    r: Float, g: Float, b: Float, a: Float,
    ambient: Float, emissive: Float,
  ) {
    Matrix.setIdentityM(modelMatrix, 0)
    Matrix.translateM(modelMatrix, 0, x, y, z)
    Matrix.scaleM(modelMatrix, 0, radius, height, radius)
    drawLit(cylinderMesh, r, g, b, a, ambient, emissive)
  }

  private fun drawLitBox(
    x: Float, y: Float, z: Float,
    sx: Float, sy: Float, sz: Float,
    r: Float, g: Float, b: Float, a: Float,
    ambient: Float, emissive: Float,
  ) {
    Matrix.setIdentityM(modelMatrix, 0)
    Matrix.translateM(modelMatrix, 0, x, y, z)
    Matrix.scaleM(modelMatrix, 0, sx, sy, sz)
    drawLit(boxMesh, r, g, b, a, ambient, emissive)
  }

  private fun drawLit(
    mesh: LitMesh,
    r: Float, g: Float, b: Float, a: Float,
    ambient: Float, emissive: Float,
  ) {
    Matrix.multiplyMM(tempView, 0, viewMatrix, 0, modelMatrix, 0)
    Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, tempView, 0)
    GLES20.glUniformMatrix4fv(litProgram.uMvpMatrix, 1, false, mvpMatrix, 0)
    GLES20.glUniformMatrix4fv(litProgram.uModelMatrix, 1, false, modelMatrix, 0)
    GLES20.glUniform4f(litProgram.uColor, r, g, b, a)
    GLES20.glUniform1f(litProgram.uAmbient, ambient)
    GLES20.glUniform1f(litProgram.uEmissive, emissive)
    mesh.draw(litProgram)
  }

  fun onDestroy() {
    if (::textures.isInitialized) {
      textures.clearAll()
    }
  }
}

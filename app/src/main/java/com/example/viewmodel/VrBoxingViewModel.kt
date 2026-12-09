package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.BoxingSoundEngine
import com.example.domain.ActivePunch
import com.example.domain.DifficultyLevel
import com.example.domain.FloatingPopup
import com.example.domain.GameScreenState
import com.example.domain.PunchPhase
import com.example.domain.PunchType
import com.example.domain.VrGazeState
import com.example.domain.VrMenuButtonId
import com.example.domain.VrMenuButtonSpec
import com.example.domain.VrUiState
import com.example.sensor.HeadGesture
import com.example.sensor.HeadTracker
import com.example.ui.theme.ChampionshipGold
import com.example.ui.theme.NeonCrimson
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonEmerald
import com.example.ui.theme.WarningAmber
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class VrBoxingViewModel(application: Application) : AndroidViewModel(application) {

  val headTracker = HeadTracker(application)
  private val soundEngine = BoxingSoundEngine()

  private val prefs = application.getSharedPreferences("vr_boxer_prefs", Context.MODE_PRIVATE)

  private val _uiState = MutableStateFlow(
    VrUiState(
      bestScore = prefs.getInt("best_score", 0),
      soundEnabled = prefs.getBoolean("sound_enabled", true),
      activeButtons = buildMenuButtons(soundEnabled = prefs.getBoolean("sound_enabled", true))
    )
  )
  val uiState: StateFlow<VrUiState> = _uiState.asStateFlow()

  private var loopJob: Job? = null
  private var nextPunchId = 1L
  private var nextPopupId = 1L
  private var timeSinceLastSpawnMs = 0f
  private var nextSpawnIntervalMs = 1500f
  private var cancelCooldownSeconds = 0f
  private var offTargetWhileArmedSeconds = 0f
  private var lastDwellQuarter = 0
  private var comboQueueCount = 0

  init {
    soundEngine.enabled = _uiState.value.soundEnabled
    observeHeadPose()
    observeHeadGestures()
    startLoop()
  }

  fun onResume() {
    headTracker.start()
  }

  fun onPause() {
    headTracker.stop()
    if (_uiState.value.screen == GameScreenState.PLAYING) {
      pauseGame()
    }
  }

  fun onManualDrag(deltaYawDeg: Float, deltaPitchDeg: Float) {
    headTracker.addManualDragOffset(deltaYawDeg, deltaPitchDeg)
  }

  fun triggerManualNodOrBack() {
    val state = _uiState.value
    if (state.gaze.armedButton != null) {
      headTracker.emitManualGesture(HeadGesture.NOD_YES)
    } else if (state.screen == GameScreenState.PLAYING) {
      pauseGame()
    } else if (state.screen == GameScreenState.PAUSED) {
      resumeGame()
    } else if (state.screen == GameScreenState.GAME_OVER) {
      returnToMenu()
    }
  }

  fun triggerManualShakeCancel() {
    if (_uiState.value.gaze.armedButton != null) {
      headTracker.emitManualGesture(HeadGesture.SHAKE_NO)
    }
  }

  private fun observeHeadPose() {
    viewModelScope.launch {
      headTracker.pose.collect { pose ->
        _uiState.update { it.copy(headPose = pose) }
      }
    }
  }

  private fun observeHeadGestures() {
    viewModelScope.launch {
      headTracker.gestures.collect { gesture ->
        val state = _uiState.value
        val armed = state.gaze.armedButton ?: return@collect
        when (gesture) {
          HeadGesture.NOD_YES -> {
            executeButtonAction(armed)
          }
          HeadGesture.SHAKE_NO -> {
            soundEngine.playCancel()
            vibrateShort(35L)
            cancelCooldownSeconds = 1.0f
            offTargetWhileArmedSeconds = 0f
            lastDwellQuarter = 0
            headTracker.gestureDetectionActive = false
            _uiState.update {
              it.copy(
                gaze = it.gaze.copy(
                  armedButton = null,
                  dwellSeconds = 0f,
                  gestureBanner = "ОТМЕНА ✕",
                  gestureBannerColor = WarningAmber,
                  gestureBannerLife = 1.4f
                )
              )
            }
          }
        }
      }
    }
  }

  private fun startLoop() {
    loopJob?.cancel()
    loopJob = viewModelScope.launch {
      var lastNs = System.nanoTime()
      while (isActive) {
        val nowNs = System.nanoTime()
        val dt = ((nowNs - lastNs) * 1e-9f).coerceIn(0.001f, 0.05f)
        lastNs = nowNs
        stepSimulation(dt)
        delay(16L)
      }
    }
  }

  private fun stepSimulation(dt: Float) {
    if (cancelCooldownSeconds > 0f) {
      cancelCooldownSeconds = (cancelCooldownSeconds - dt).coerceAtLeast(0f)
    }

    val current = _uiState.value
    val nextGaze = stepGaze(current, dt)

    if (current.screen == GameScreenState.PLAYING) {
      stepCombat(current, nextGaze, dt)
    } else {
      val decayHit = (current.hitFlashAlpha - dt * 2.5f).coerceAtLeast(0f)
      val decayDodge = (current.dodgeFlashAlpha - dt * 2.5f).coerceAtLeast(0f)
      val decayShake = (current.cameraShake - dt * 3.5f).coerceAtLeast(0f)
      _uiState.update {
        it.copy(
          gaze = nextGaze,
          hitFlashAlpha = decayHit,
          dodgeFlashAlpha = decayDodge,
          cameraShake = decayShake,
          opponentBobPhase = it.opponentBobPhase + dt * 2.2f
        )
      }
    }
  }

  private fun stepGaze(state: VrUiState, dt: Float): VrGazeState {
    val pose = state.headPose
    val buttons = state.activeButtons
    val bannerLife = (state.gaze.gestureBannerLife - dt).coerceAtLeast(0f)
    val bannerText = if (bannerLife > 0f) state.gaze.gestureBanner else null

    val lookedButton = buttons.firstOrNull { btn ->
      abs(pose.yawDeg - btn.yawCenterDeg) <= btn.halfWidthDeg &&
        abs(pose.pitchDeg - btn.pitchCenterDeg) <= btn.halfHeightDeg
    }

    val currentArmed = state.gaze.armedButton
    if (currentArmed != null) {
      headTracker.gestureDetectionActive = true
      val armedSpec = buttons.firstOrNull { it.id == currentArmed }
      val stillNearArmed = armedSpec != null &&
        abs(pose.yawDeg - armedSpec.yawCenterDeg) <= armedSpec.halfWidthDeg + 14f &&
        abs(pose.pitchDeg - armedSpec.pitchCenterDeg) <= armedSpec.halfHeightDeg + 14f

      if (stillNearArmed) {
        offTargetWhileArmedSeconds = 0f
      } else {
        offTargetWhileArmedSeconds += dt
        if (offTargetWhileArmedSeconds > 1.25f) {
          headTracker.gestureDetectionActive = false
          offTargetWhileArmedSeconds = 0f
          lastDwellQuarter = 0
          return state.gaze.copy(
            hoveredButton = lookedButton?.id,
            armedButton = null,
            dwellSeconds = 0f,
            gestureBanner = bannerText,
            gestureBannerLife = bannerLife
          )
        }
      }

      return state.gaze.copy(
        hoveredButton = currentArmed,
        dwellSeconds = VrGazeState.DWELL_THRESHOLD_SECONDS,
        gestureBanner = bannerText,
        gestureBannerLife = bannerLife
      )
    }

    headTracker.gestureDetectionActive = false
    if (cancelCooldownSeconds > 0f) {
      return state.gaze.copy(
        hoveredButton = lookedButton?.id,
        dwellSeconds = 0f,
        gestureBanner = bannerText,
        gestureBannerLife = bannerLife
      )
    }

    if (lookedButton == null) {
      val decayed = (state.gaze.dwellSeconds - dt * 3.5f).coerceAtLeast(0f)
      if (decayed == 0f) lastDwellQuarter = 0
      return state.gaze.copy(
        hoveredButton = null,
        dwellSeconds = decayed,
        gestureBanner = bannerText,
        gestureBannerLife = bannerLife
      )
    }

    val sameButton = state.gaze.hoveredButton == lookedButton.id
    val newDwell = if (sameButton) {
      (state.gaze.dwellSeconds + dt).coerceAtMost(VrGazeState.DWELL_THRESHOLD_SECONDS)
    } else {
      lastDwellQuarter = 0
      dt
    }

    val quarter = ((newDwell / VrGazeState.DWELL_THRESHOLD_SECONDS) * 4f).toInt()
    if (quarter > lastDwellQuarter && quarter in 1..3) {
      lastDwellQuarter = quarter
      soundEngine.playTick()
    }

    return if (newDwell >= VrGazeState.DWELL_THRESHOLD_SECONDS) {
      soundEngine.playArm()
      vibrateShort(40L)
      headTracker.gestureDetectionActive = true
      offTargetWhileArmedSeconds = 0f
      state.gaze.copy(
        hoveredButton = lookedButton.id,
        dwellSeconds = VrGazeState.DWELL_THRESHOLD_SECONDS,
        armedButton = lookedButton.id,
        gestureBanner = "ПОДСВЕЧЕНО • КИВНИ (ДА) / ПОКАЧАЙ (НЕТ)",
        gestureBannerColor = lookedButton.accentColor,
        gestureBannerLife = 2.2f
      )
    } else {
      state.gaze.copy(
        hoveredButton = lookedButton.id,
        dwellSeconds = newDwell,
        gestureBanner = bannerText,
        gestureBannerLife = bannerLife
      )
    }
  }

  private fun stepCombat(state: VrUiState, nextGaze: VrGazeState, dt: Float) {
    val diff = state.selectedDifficulty
    val elapsed = state.elapsedSeconds + dt
    val roundNum = (elapsed / 30f).toInt() + 1

    // Dynamic intensity ramp per round (gentle so Rookie stays approachable)
    val speedScale = (1f + (roundNum - 1) * 0.06f).coerceAtMost(1.35f)

    timeSinceLastSpawnMs += dt * 1000f
    val updatedPunches = mutableListOf<ActivePunch>()
    val updatedPopups = state.popups
      .mapNotNull { popup ->
        val nextLife = popup.life - dt * 1.15f
        if (nextLife > 0f) popup.copy(life = nextLife, worldY = popup.worldY + dt * 0.14f) else null
      }
      .toMutableList()

    var hp = state.hp
    var score = state.score
    var combo = state.combo
    var maxCombo = state.maxCombo
    var dodgesCount = state.dodgesCount
    var hitsTaken = state.hitsTaken
    var hitFlash = (state.hitFlashAlpha - dt * 2.8f).coerceAtLeast(0f)
    var dodgeFlash = (state.dodgeFlashAlpha - dt * 2.8f).coerceAtLeast(0f)
    var shake = (state.cameraShake - dt * 4.0f).coerceAtLeast(0f)
    var recoil = (state.opponentHitRecoil - dt * 3.0f).coerceAtLeast(0f)

    // Spawn new punches aimed at where the player's head currently is
    if (timeSinceLastSpawnMs >= nextSpawnIntervalMs && state.activePunches.size < 3) {
      timeSinceLastSpawnMs = 0f
      val newPunch = createRandomPunch(diff, state.headPose)
      updatedPunches.add(newPunch)
      if (comboQueueCount > 0) {
        comboQueueCount--
        nextSpawnIntervalMs = (diff.spawnIntervalMs * 0.44f / speedScale).coerceAtLeast(310f)
      } else {
        val isStartingCombo = Random.nextFloat() < diff.comboChance
        if (isStartingCombo) {
          comboQueueCount = if (diff == DifficultyLevel.DODGER) 2 else 1
          nextSpawnIntervalMs = (diff.spawnIntervalMs * 0.48f / speedScale).coerceAtLeast(330f)
        } else {
          val jitter = Random.nextFloat() * 0.35f + 0.82f
          nextSpawnIntervalMs = (diff.spawnIntervalMs * jitter / speedScale).coerceAtLeast(420f)
        }
      }
    }

    for (punch in state.activePunches) {
      when (punch.phase) {
        PunchPhase.WINDUP -> {
          val nextProg = punch.phaseProgress + (dt * speedScale) / diff.windupSeconds
          if (nextProg >= 1f) {
            soundEngine.playWhoosh()
            updatedPunches.add(
              punch.copy(
                phase = PunchPhase.STRIKING,
                phaseProgress = nextProg - 1f
              )
            )
          } else {
            updatedPunches.add(punch.copy(phaseProgress = nextProg))
          }
        }

        PunchPhase.STRIKING -> {
          val nextProg = punch.phaseProgress + (dt * speedScale) / diff.strikeSeconds
          if (nextProg >= 1f) {
            val hit = checkPunchHit(punch, state.headPose)
            if (hit) {
              hp = (hp - 1).coerceAtLeast(0)
              combo = 0
              hitsTaken++
              hitFlash = 0.88f
              shake = 1.0f
              soundEngine.playHit()
              vibrateShort(130L)
              updatedPopups.add(
                FloatingPopup(
                  id = nextPopupId++,
                  text = "ПРОПУСТИЛ!",
                  worldX = punch.targetX,
                  worldY = punch.targetY + 0.10f,
                  color = NeonCrimson,
                  life = 1.0f
                )
              )
            } else {
              combo++
              if (combo > maxCombo) maxCombo = combo
              dodgesCount++
              val points = (100 * diff.scoreMultiplier * (1f + (combo - 1).coerceAtMost(8) * 0.25f)).toInt()
              score += points
              dodgeFlash = 0.62f
              recoil = 0.8f
              soundEngine.playDodge(combo)
              val dy = state.headPose.dodgeY * 0.34f - punch.targetY
              val dx = state.headPose.dodgeX * 0.36f - punch.targetX
              val dodgeWord = when {
                state.headPose.pullBack >= 0.42f -> "ОТКЛОН! +$points"
                dy <= -0.10f -> "НЫРОК! +$points"
                dy >= 0.11f -> "ВВЕРХ! +$points"
                dx < -0.10f -> "УКЛОН ← +$points"
                dx > 0.10f -> "УКЛОН → +$points"
                else -> "ЧИСТО! +$points"
              }
              updatedPopups.add(
                FloatingPopup(
                  id = nextPopupId++,
                  text = dodgeWord,
                  worldX = (state.headPose.dodgeX * 0.36f).coerceIn(-0.45f, 0.45f),
                  worldY = (state.headPose.dodgeY * 0.34f + 0.14f).coerceIn(-0.25f, 0.35f),
                  color = if (combo >= 5) ChampionshipGold else NeonEmerald,
                  life = 1.0f
                )
              )
            }
          } else {
            updatedPunches.add(punch.copy(phaseProgress = nextProg))
          }
        }

        PunchPhase.RESOLVED -> Unit
      }
    }

    val bestScore = maxOf(state.bestScore, score)
    if (bestScore > state.bestScore) {
      prefs.edit().putInt("best_score", bestScore).apply()
    }

    if (hp <= 0) {
      soundEngine.playBell()
      vibrateShort(220L)
      headTracker.gestureDetectionActive = false
      _uiState.update {
        it.copy(
          screen = GameScreenState.GAME_OVER,
          gaze = VrGazeState(
            gestureBanner = "НОКАУТ! СЧЁТ: $score",
            gestureBannerColor = NeonCrimson,
            gestureBannerLife = 2.5f
          ),
          hp = 0,
          score = score,
          bestScore = bestScore,
          combo = 0,
          maxCombo = maxCombo,
          dodgesCount = dodgesCount,
          hitsTaken = hitsTaken,
          roundNumber = roundNum,
          elapsedSeconds = elapsed,
          activePunches = emptyList(),
          popups = updatedPopups,
          hitFlashAlpha = 0.95f,
          dodgeFlashAlpha = 0f,
          cameraShake = 1.0f,
          activeButtons = buildGameOverButtons()
        )
      }
      return
    }

    if (roundNum > state.roundNumber) {
      soundEngine.playBell()
      updatedPopups.add(
        FloatingPopup(
          id = nextPopupId++,
          text = "РАУНД $roundNum!",
          worldX = 0f,
          worldY = 0.30f,
          color = ChampionshipGold,
          life = 1.3f
        )
      )
    }

    _uiState.update {
      it.copy(
        gaze = nextGaze,
        hp = hp,
        score = score,
        bestScore = bestScore,
        combo = combo,
        maxCombo = maxCombo,
        dodgesCount = dodgesCount,
        hitsTaken = hitsTaken,
        roundNumber = roundNum,
        elapsedSeconds = elapsed,
        activePunches = updatedPunches,
        popups = updatedPopups,
        hitFlashAlpha = hitFlash,
        dodgeFlashAlpha = dodgeFlash,
        cameraShake = shake,
        opponentBobPhase = it.opponentBobPhase + dt * (2.6f * speedScale),
        opponentHitRecoil = recoil
      )
    }
  }

  internal fun createRandomPunch(
    diff: DifficultyLevel,
    pose: com.example.domain.HeadPose,
  ): ActivePunch {
    val playerCrouchedLow = pose.dodgeY <= -0.35f
    val playerCampingBack = pose.pullBack >= 0.42f

    val allowedTypes = when {
      // Counter lean-back camping with lunging overhands/crosses
      playerCampingBack -> listOf(
        PunchType.OVERHAND,
        PunchType.RIGHT_CROSS,
        PunchType.LEFT_JAB
      )
      // Counter low crouch camping with uppercuts and low straights/hooks
      playerCrouchedLow && diff != DifficultyLevel.ROOKIE -> listOf(
        PunchType.UPPERCUT,
        PunchType.LEFT_JAB,
        PunchType.RIGHT_CROSS,
        PunchType.LEFT_HOOK,
        PunchType.RIGHT_HOOK
      )
      diff == DifficultyLevel.ROOKIE -> listOf(
        PunchType.LEFT_JAB,
        PunchType.RIGHT_CROSS,
        PunchType.LEFT_HOOK,
        PunchType.RIGHT_HOOK
      )
      diff == DifficultyLevel.AMATEUR -> listOf(
        PunchType.LEFT_JAB,
        PunchType.RIGHT_CROSS,
        PunchType.LEFT_HOOK,
        PunchType.RIGHT_HOOK,
        PunchType.OVERHAND
      )
      else -> PunchType.entries
    }
    val type = allowedTypes[Random.nextInt(allowedTypes.size)]
    val startX = when (type.hand) {
      com.example.domain.PunchHand.LEFT -> -0.32f
      com.example.domain.PunchHand.RIGHT -> 0.32f
    }
    val startY = when (type) {
      PunchType.UPPERCUT -> -0.24f
      PunchType.OVERHAND -> 0.24f
      else -> 0.04f
    }

    // Aim directly at where the player's head currently is (with tiny natural variation)
    val playerMetersX = (pose.dodgeX * 0.36f).coerceIn(-0.42f, 0.42f)
    val playerMetersY = (pose.dodgeY * 0.34f).coerceIn(-0.38f, 0.20f)
    val jitterX = (Random.nextFloat() - 0.5f) * 0.05f
    val jitterY = (Random.nextFloat() - 0.5f) * 0.04f

    val targetX = (playerMetersX + jitterX).coerceIn(-0.44f, 0.44f)
    val targetY = (playerMetersY + jitterY).coerceIn(-0.40f, 0.22f)

    val arcBendX = when (type) {
      PunchType.LEFT_HOOK -> -0.52f
      PunchType.RIGHT_HOOK -> 0.52f
      PunchType.OVERHAND -> -0.22f
      else -> 0f
    }
    val arcBendY = when (type) {
      PunchType.UPPERCUT -> -0.34f
      PunchType.OVERHAND -> 0.30f
      else -> 0.03f
    }

    return ActivePunch(
      id = nextPunchId++,
      type = type,
      phase = PunchPhase.WINDUP,
      phaseProgress = 0f,
      startX = startX,
      startY = startY,
      targetX = targetX,
      targetY = targetY,
      arcBendX = arcBendX,
      arcBendY = arcBendY,
      extraReach = playerCampingBack
    )
  }

  internal fun checkPunchHit(
    punch: ActivePunch,
    pose: com.example.domain.HeadPose,
  ): Boolean {
    val headX = pose.dodgeX * 0.36f
    val headY = pose.dodgeY * 0.34f
    val dx = abs(headX - punch.targetX)
    val dy = headY - punch.targetY

    // Pull-back / layback dodge: standard strikes fall short if pulled back (>= 0.42);
    // lunging extra-reach punches (thrown if player was already camping back) require deeper pull-back (>= 0.88) or slip/duck.
    val pulledBack = if (punch.extraReach) pose.pullBack >= 0.88f else pose.pullBack >= 0.42f
    if (pulledBack) return false

    return when (punch.type) {
      PunchType.LEFT_HOOK, PunchType.RIGHT_HOOK -> {
        val duckedUnder = dy <= -0.11f
        val poppedAbove = punch.targetY <= -0.12f && dy >= 0.12f
        val slippedWide = dx >= 0.16f
        !(duckedUnder || poppedAbove || slippedWide)
      }
      PunchType.OVERHAND -> {
        val duckedUnder = dy <= -0.12f
        val slippedSide = dx >= 0.14f
        !(duckedUnder || slippedSide)
      }
      PunchType.UPPERCUT -> {
        // Rising strike up center: must slip sideways or pull back (ducking down doesn't evade)
        val slippedSide = dx >= 0.12f
        !slippedSide
      }
      PunchType.LEFT_JAB, PunchType.RIGHT_CROSS -> {
        val slippedSide = dx >= 0.12f
        val duckedUnder = dy <= -0.12f
        val poppedAbove = punch.targetY <= -0.12f && dy >= 0.12f
        !(slippedSide || duckedUnder || poppedAbove)
      }
    }
  }

  private fun executeButtonAction(buttonId: VrMenuButtonId) {
    headTracker.gestureDetectionActive = false
    lastDwellQuarter = 0
    offTargetWhileArmedSeconds = 0f

    when (buttonId) {
      VrMenuButtonId.DIFFICULTY_ROOKIE -> startMatch(DifficultyLevel.ROOKIE)
      VrMenuButtonId.DIFFICULTY_AMATEUR -> startMatch(DifficultyLevel.AMATEUR)
      VrMenuButtonId.DIFFICULTY_PRO -> startMatch(DifficultyLevel.PRO)
      VrMenuButtonId.DIFFICULTY_DODGER -> startMatch(DifficultyLevel.DODGER)
      VrMenuButtonId.CALIBRATE -> {
        headTracker.calibrateCenter()
        soundEngine.playArm()
        vibrateShort(50L)
        _uiState.update {
          it.copy(
            gaze = VrGazeState(
              gestureBanner = "ЦЕНТР ОТКАЛИБРОВАН ✓",
              gestureBannerColor = NeonCyan,
              gestureBannerLife = 1.6f
            )
          )
        }
      }
      VrMenuButtonId.SOUND_TOGGLE -> {
        val nextSound = !_uiState.value.soundEnabled
        soundEngine.enabled = nextSound
        prefs.edit().putBoolean("sound_enabled", nextSound).apply()
        if (nextSound) soundEngine.playArm()
        vibrateShort(40L)
        _uiState.update {
          it.copy(
            soundEnabled = nextSound,
            activeButtons = buildMenuButtons(nextSound),
            gaze = VrGazeState(
              gestureBanner = if (nextSound) "ЗВУК ВКЛЮЧЁН ✓" else "ЗВУК ВЫКЛЮЧЕН",
              gestureBannerColor = NeonCyan,
              gestureBannerLife = 1.4f
            )
          )
        }
      }
      VrMenuButtonId.IN_GAME_PAUSE -> pauseGame()
      VrMenuButtonId.PAUSE_RESUME -> resumeGame()
      VrMenuButtonId.PAUSE_RESTART -> startMatch(_uiState.value.selectedDifficulty)
      VrMenuButtonId.PAUSE_MENU -> returnToMenu()
      VrMenuButtonId.GAMEOVER_RETRY -> startMatch(_uiState.value.selectedDifficulty)
      VrMenuButtonId.GAMEOVER_MENU -> returnToMenu()
    }
  }

  private fun startMatch(difficulty: DifficultyLevel) {
    headTracker.calibrateCenter()
    soundEngine.playBell()
    vibrateShort(70L)
    timeSinceLastSpawnMs = difficulty.spawnIntervalMs * 0.55f
    nextSpawnIntervalMs = difficulty.spawnIntervalMs.toFloat()
    comboQueueCount = 0

    _uiState.update {
      it.copy(
        screen = GameScreenState.PLAYING,
        selectedDifficulty = difficulty,
        hp = difficulty.maxHp,
        maxHp = difficulty.maxHp,
        score = 0,
        combo = 0,
        maxCombo = 0,
        dodgesCount = 0,
        hitsTaken = 0,
        roundNumber = 1,
        elapsedSeconds = 0f,
        activePunches = emptyList(),
        popups = listOf(
          FloatingPopup(
            id = nextPopupId++,
            text = "БОЙ! ${difficulty.titleRu.uppercase()}",
            worldX = 0f,
            worldY = 0.25f,
            color = difficulty.accentColor,
            life = 1.4f
          )
        ),
        hitFlashAlpha = 0f,
        dodgeFlashAlpha = 0f,
        cameraShake = 0f,
        gaze = VrGazeState(
          gestureBanner = "УКЛОНЯЙСЯ И НЫРЯЙ ГОЛОВОЙ!",
          gestureBannerColor = difficulty.accentColor,
          gestureBannerLife = 2.2f
        ),
        activeButtons = buildInGameButtons()
      )
    }
  }

  fun pauseGame() {
    if (_uiState.value.screen != GameScreenState.PLAYING) return
    soundEngine.playCancel()
    headTracker.gestureDetectionActive = false
    _uiState.update {
      it.copy(
        screen = GameScreenState.PAUSED,
        gaze = VrGazeState(),
        activeButtons = buildPauseButtons()
      )
    }
  }

  private fun resumeGame() {
    headTracker.calibrateCenter()
    soundEngine.playBell()
    _uiState.update {
      it.copy(
        screen = GameScreenState.PLAYING,
        gaze = VrGazeState(),
        activeButtons = buildInGameButtons()
      )
    }
  }

  fun returnToMenu() {
    headTracker.calibrateCenter()
    soundEngine.playArm()
    headTracker.gestureDetectionActive = false
    _uiState.update {
      it.copy(
        screen = GameScreenState.MENU,
        activePunches = emptyList(),
        popups = emptyList(),
        hitFlashAlpha = 0f,
        dodgeFlashAlpha = 0f,
        cameraShake = 0f,
        gaze = VrGazeState(),
        activeButtons = buildMenuButtons(it.soundEnabled)
      )
    }
  }

  private fun buildMenuButtons(soundEnabled: Boolean): List<VrMenuButtonSpec> {
    return listOf(
      VrMenuButtonSpec(
        id = VrMenuButtonId.DIFFICULTY_ROOKIE,
        title = DifficultyLevel.ROOKIE.titleRu.uppercase(),
        subtitle = DifficultyLevel.ROOKIE.subtitleRu,
        yawCenterDeg = -10.5f,
        pitchCenterDeg = 7.0f,
        halfWidthDeg = 8.8f,
        halfHeightDeg = 4.6f,
        accentColor = DifficultyLevel.ROOKIE.accentColor
      ),
      VrMenuButtonSpec(
        id = VrMenuButtonId.DIFFICULTY_AMATEUR,
        title = DifficultyLevel.AMATEUR.titleRu.uppercase(),
        subtitle = DifficultyLevel.AMATEUR.subtitleRu,
        yawCenterDeg = 10.5f,
        pitchCenterDeg = 7.0f,
        halfWidthDeg = 8.8f,
        halfHeightDeg = 4.6f,
        accentColor = DifficultyLevel.AMATEUR.accentColor
      ),
      VrMenuButtonSpec(
        id = VrMenuButtonId.DIFFICULTY_PRO,
        title = DifficultyLevel.PRO.titleRu.uppercase(),
        subtitle = DifficultyLevel.PRO.subtitleRu,
        yawCenterDeg = -10.5f,
        pitchCenterDeg = -4.2f,
        halfWidthDeg = 8.8f,
        halfHeightDeg = 4.6f,
        accentColor = DifficultyLevel.PRO.accentColor
      ),
      VrMenuButtonSpec(
        id = VrMenuButtonId.DIFFICULTY_DODGER,
        title = DifficultyLevel.DODGER.titleRu.uppercase(),
        subtitle = DifficultyLevel.DODGER.subtitleRu,
        yawCenterDeg = 10.5f,
        pitchCenterDeg = -4.2f,
        halfWidthDeg = 8.8f,
        halfHeightDeg = 4.6f,
        accentColor = DifficultyLevel.DODGER.accentColor
      ),
      VrMenuButtonSpec(
        id = VrMenuButtonId.CALIBRATE,
        title = "КАЛИБРОВКА",
        subtitle = "Сброс центра",
        yawCenterDeg = -10.0f,
        pitchCenterDeg = -14.2f,
        halfWidthDeg = 8.2f,
        halfHeightDeg = 3.2f,
        accentColor = NeonCyan
      ),
      VrMenuButtonSpec(
        id = VrMenuButtonId.SOUND_TOGGLE,
        title = if (soundEnabled) "ЗВУК: ВКЛ" else "ЗВУК: ВЫКЛ",
        subtitle = "Аудио арены",
        yawCenterDeg = 10.0f,
        pitchCenterDeg = -14.2f,
        halfWidthDeg = 8.2f,
        halfHeightDeg = 3.2f,
        accentColor = if (soundEnabled) NeonEmerald else WarningAmber
      )
    )
  }

  private fun buildInGameButtons(): List<VrMenuButtonSpec> {
    return listOf(
      VrMenuButtonSpec(
        id = VrMenuButtonId.IN_GAME_PAUSE,
        title = "ПАУЗА",
        subtitle = "Смотри вверх 4с",
        yawCenterDeg = 0f,
        pitchCenterDeg = 25.5f,
        halfWidthDeg = 10.0f,
        halfHeightDeg = 5.0f,
        accentColor = ChampionshipGold
      )
    )
  }

  private fun buildPauseButtons(): List<VrMenuButtonSpec> {
    return listOf(
      VrMenuButtonSpec(
        id = VrMenuButtonId.PAUSE_RESUME,
        title = "ПРОДОЛЖИТЬ",
        subtitle = "Вернуться в бой",
        yawCenterDeg = 0f,
        pitchCenterDeg = 6.5f,
        halfWidthDeg = 11.0f,
        halfHeightDeg = 4.4f,
        accentColor = NeonEmerald
      ),
      VrMenuButtonSpec(
        id = VrMenuButtonId.PAUSE_RESTART,
        title = "ЗАНОВО",
        subtitle = "Новый раунд",
        yawCenterDeg = -10.5f,
        pitchCenterDeg = -5.5f,
        halfWidthDeg = 8.5f,
        halfHeightDeg = 4.2f,
        accentColor = NeonCyan
      ),
      VrMenuButtonSpec(
        id = VrMenuButtonId.PAUSE_MENU,
        title = "В МЕНЮ",
        subtitle = "Выбор сложности",
        yawCenterDeg = 10.5f,
        pitchCenterDeg = -5.5f,
        halfWidthDeg = 8.5f,
        halfHeightDeg = 4.2f,
        accentColor = WarningAmber
      )
    )
  }

  private fun buildGameOverButtons(): List<VrMenuButtonSpec> {
    return listOf(
      VrMenuButtonSpec(
        id = VrMenuButtonId.GAMEOVER_RETRY,
        title = "РЕВАНШ",
        subtitle = "Сыграть ещё раз",
        yawCenterDeg = -10.5f,
        pitchCenterDeg = -8.5f,
        halfWidthDeg = 8.8f,
        halfHeightDeg = 4.4f,
        accentColor = NeonEmerald
      ),
      VrMenuButtonSpec(
        id = VrMenuButtonId.GAMEOVER_MENU,
        title = "В МЕНЮ",
        subtitle = "Сменить сложность",
        yawCenterDeg = 10.5f,
        pitchCenterDeg = -8.5f,
        halfWidthDeg = 8.8f,
        halfHeightDeg = 4.4f,
        accentColor = NeonCyan
      )
    )
  }

  @Suppress("DEPRECATION")
  private fun vibrateShort(durationMs: Long) {
    try {
      val context = getApplication<Application>()
      val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        manager?.defaultVibrator
      } else {
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
      } ?: return

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        vibrator.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
      } else {
        vibrator.vibrate(durationMs)
      }
    } catch (_: Throwable) {
    }
  }

  override fun onCleared() {
    super.onCleared()
    loopJob?.cancel()
    headTracker.stop()
    soundEngine.release()
  }
}

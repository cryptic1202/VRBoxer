package com.example.domain

import androidx.compose.ui.graphics.Color
import com.example.ui.theme.ChampionshipGold
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonEmerald
import com.example.ui.theme.NeonViolet

enum class DifficultyLevel(
  val titleRu: String,
  val subtitleRu: String,
  val accentColor: Color,
  val spawnIntervalMs: Long,
  val windupSeconds: Float,
  val strikeSeconds: Float,
  val maxHp: Int,
  val scoreMultiplier: Float,
  val comboChance: Float,
) {
  ROOKIE(
    titleRu = "Новичок",
    subtitleRu = "Плавный темп • 5 HP",
    accentColor = NeonEmerald,
    spawnIntervalMs = 1750L,
    windupSeconds = 0.68f,
    strikeSeconds = 1.15f,
    maxHp = 5,
    scoreMultiplier = 1.0f,
    comboChance = 0.08f
  ),
  AMATEUR(
    titleRu = "Хорошист",
    subtitleRu = "Джебы и хуки • 4 HP",
    accentColor = NeonCyan,
    spawnIntervalMs = 1320L,
    windupSeconds = 0.52f,
    strikeSeconds = 0.88f,
    maxHp = 4,
    scoreMultiplier = 1.35f,
    comboChance = 0.22f
  ),
  PRO(
    titleRu = "Про",
    subtitleRu = "Быстрые серии • 3 HP",
    accentColor = ChampionshipGold,
    spawnIntervalMs = 960L,
    windupSeconds = 0.39f,
    strikeSeconds = 0.66f,
    maxHp = 3,
    scoreMultiplier = 1.8f,
    comboChance = 0.38f
  ),
  DODGER(
    titleRu = "Доджер",
    subtitleRu = "Шквал ударов • Экстрим",
    accentColor = NeonViolet,
    spawnIntervalMs = 670L,
    windupSeconds = 0.28f,
    strikeSeconds = 0.50f,
    maxHp = 3,
    scoreMultiplier = 2.6f,
    comboChance = 0.55f
  )
}

enum class PunchHand {
  LEFT,
  RIGHT
}

enum class PunchType(
  val labelRu: String,
  val dodgeHintRu: String,
  val hand: PunchHand,
) {
  LEFT_JAB("ДЖЕБ", "УКЛОН ⇄", PunchHand.LEFT),
  RIGHT_CROSS("КРОСС", "УКЛОН ⇄", PunchHand.RIGHT),
  LEFT_HOOK("ЛЕВЫЙ ХУК", "НЫРОК ↓", PunchHand.LEFT),
  RIGHT_HOOK("ПРАВЫЙ ХУК", "НЫРОК ↓", PunchHand.RIGHT),
  UPPERCUT("АППЕРКОТ", "В СТОРОНУ ⇄", PunchHand.RIGHT),
  OVERHAND("ОВЕРХЕНД", "НЫРОК ↓", PunchHand.LEFT)
}

enum class PunchPhase {
  WINDUP,
  STRIKING,
  RESOLVED
}

data class ActivePunch(
  val id: Long,
  val type: PunchType,
  val phase: PunchPhase,
  val phaseProgress: Float, // 0..1 within current phase
  val startX: Float,        // world X at opponent shoulder (-0.35..0.35)
  val startY: Float,        // world Y at opponent shoulder
  val targetX: Float,       // impact X in player head-box (-0.42..0.42)
  val targetY: Float,       // impact Y in player head-box (meters)
  val arcBendX: Float,      // lateral hook curve amplitude
  val arcBendY: Float,      // vertical arc amplitude
  val extraReach: Boolean = false,
  val wasHit: Boolean = false
)

data class FloatingPopup(
  val id: Long,
  val text: String,
  val worldX: Float,
  val worldY: Float,
  val color: Color,
  val life: Float // 1.0 -> 0.0
)

enum class GameScreenState {
  MENU,
  PLAYING,
  PAUSED,
  GAME_OVER
}

enum class VrMenuButtonId {
  DIFFICULTY_ROOKIE,
  DIFFICULTY_AMATEUR,
  DIFFICULTY_PRO,
  DIFFICULTY_DODGER,
  CALIBRATE,
  SOUND_TOGGLE,
  PAUSE_RESUME,
  PAUSE_RESTART,
  PAUSE_MENU,
  GAMEOVER_RETRY,
  GAMEOVER_MENU,
  IN_GAME_PAUSE
}

data class VrMenuButtonSpec(
  val id: VrMenuButtonId,
  val title: String,
  val subtitle: String,
  val yawCenterDeg: Float,
  val pitchCenterDeg: Float,
  val halfWidthDeg: Float,
  val halfHeightDeg: Float,
  val accentColor: Color
)

data class VrGazeState(
  val hoveredButton: VrMenuButtonId? = null,
  val dwellSeconds: Float = 0f,
  val armedButton: VrMenuButtonId? = null,
  val gestureBanner: String? = null,
  val gestureBannerColor: Color = NeonCyan,
  val gestureBannerLife: Float = 0f
) {
  val dwellProgress: Float
    get() = (dwellSeconds / DWELL_THRESHOLD_SECONDS).coerceIn(0f, 1f)

  companion object {
    const val DWELL_THRESHOLD_SECONDS = 4.0f
  }
}

data class HeadPose(
  val yawDeg: Float = 0f,      // +Right, -Left
  val pitchDeg: Float = 0f,    // +Up, -Down
  val rollDeg: Float = 0f,     // +TiltRight, -TiltLeft
  val dodgeX: Float = 0f,      // -1.2 (left) .. +1.2 (right)
  val dodgeY: Float = 0f,      // -1.2 (duck down) .. +0.6 (lean up)
  val pullBack: Float = 0f,    // 0.0 (neutral) .. 1.15 (leaned/pulled back)
  val hasSensors: Boolean = true,
  val headToWorldMatrix: FloatArray = FloatArray(16).apply {
    this[0] = 1f; this[5] = 1f; this[10] = 1f; this[15] = 1f
  },
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is HeadPose) return false
    return yawDeg == other.yawDeg &&
      pitchDeg == other.pitchDeg &&
      rollDeg == other.rollDeg &&
      dodgeX == other.dodgeX &&
      dodgeY == other.dodgeY &&
      pullBack == other.pullBack &&
      hasSensors == other.hasSensors &&
      headToWorldMatrix.contentEquals(other.headToWorldMatrix)
  }

  override fun hashCode(): Int {
    var result = yawDeg.hashCode()
    result = 31 * result + pitchDeg.hashCode()
    result = 31 * result + rollDeg.hashCode()
    result = 31 * result + dodgeX.hashCode()
    result = 31 * result + dodgeY.hashCode()
    result = 31 * result + pullBack.hashCode()
    result = 31 * result + hasSensors.hashCode()
    result = 31 * result + headToWorldMatrix.contentHashCode()
    return result
  }
}

data class VrUiState(
  val screen: GameScreenState = GameScreenState.MENU,
  val selectedDifficulty: DifficultyLevel = DifficultyLevel.ROOKIE,
  val headPose: HeadPose = HeadPose(),
  val gaze: VrGazeState = VrGazeState(),
  val hp: Int = 5,
  val maxHp: Int = 5,
  val score: Int = 0,
  val bestScore: Int = 0,
  val combo: Int = 0,
  val maxCombo: Int = 0,
  val dodgesCount: Int = 0,
  val hitsTaken: Int = 0,
  val roundNumber: Int = 1,
  val elapsedSeconds: Float = 0f,
  val soundEnabled: Boolean = true,
  val activePunches: List<ActivePunch> = emptyList(),
  val popups: List<FloatingPopup> = emptyList(),
  val hitFlashAlpha: Float = 0f,
  val dodgeFlashAlpha: Float = 0f,
  val cameraShake: Float = 0f,
  val opponentBobPhase: Float = 0f,
  val opponentHitRecoil: Float = 0f,
  val activeButtons: List<VrMenuButtonSpec> = emptyList()
)

package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.domain.DifficultyLevel
import com.example.domain.GameScreenState
import com.example.domain.HeadPose
import com.example.domain.VrMenuButtonId
import com.example.viewmodel.VrBoxingViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @get:Rule
  val composeRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("VR Boxer", appName)
  }

  @Test
  fun `vr stereo arena renders in MainActivity`() {
    composeRule.mainClock.autoAdvance = false
    composeRule.mainClock.advanceTimeBy(64)
    composeRule.onNodeWithTag("vr_stereo_arena_root").assertIsDisplayed()
    composeRule.onNodeWithTag("vr_stereo_canvas").assertIsDisplayed()
  }

  @Test
  fun `difficulty levels contain all four Russian modes`() {
    val titles = DifficultyLevel.entries.map { it.titleRu }
    assertEquals(listOf("Новичок", "Хорошист", "Про", "Доджер"), titles)
  }

  @Test
  fun `viewModel initializes menu with four difficulty buttons and utility controls`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val vm = VrBoxingViewModel(app)
    val state = vm.uiState.value
    assertEquals(GameScreenState.MENU, state.screen)
    val ids = state.activeButtons.map { it.id }
    assertTrue(ids.contains(VrMenuButtonId.DIFFICULTY_ROOKIE))
    assertTrue(ids.contains(VrMenuButtonId.DIFFICULTY_AMATEUR))
    assertTrue(ids.contains(VrMenuButtonId.DIFFICULTY_PRO))
    assertTrue(ids.contains(VrMenuButtonId.DIFFICULTY_DODGER))
    assertTrue(ids.contains(VrMenuButtonId.CALIBRATE))
    assertTrue(ids.contains(VrMenuButtonId.SOUND_TOGGLE))
  }

  @Test
  fun `headTracker produces valid gravity-locked 3DoF matrix and finite pose`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val vm = VrBoxingViewModel(app)
    vm.headTracker.processRotationVectorForTest(floatArrayOf(0f, 0f, 0f, 1f), 1_000_000L)
    vm.headTracker.processRotationVectorForTest(floatArrayOf(0.1f, 0.05f, 0.02f, 0.99f), 20_000_000L)
    val pose = vm.headTracker.pose.value
    assertTrue(pose.yawDeg.isFinite())
    assertTrue(pose.pitchDeg.isFinite())
    assertTrue(pose.rollDeg.isFinite())
    assertEquals(16, pose.headToWorldMatrix.size)
    assertTrue(pose.headToWorldMatrix.all { it.isFinite() })
  }

  @Test
  fun `punches aim at current head position so static leaned camping gets hit`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val vm = VrBoxingViewModel(app)
    val campedPose = HeadPose(dodgeX = -0.85f, dodgeY = -0.75f, pullBack = 0f)
    val punch = vm.createRandomPunch(DifficultyLevel.PRO, campedPose)
    // Standing still in that same leaned/ducked pose must result in a hit
    assertTrue(vm.checkPunchHit(punch, campedPose))
    // Actively slipping to the opposite side dodges the aimed punch
    val dodgedPose = HeadPose(dodgeX = 0.25f, dodgeY = -0.75f, pullBack = 0f)
    assertFalse(vm.checkPunchHit(punch, dodgedPose))
  }

  @Test
  fun `pulling head and back backward dodges standard punches`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val vm = VrBoxingViewModel(app)
    val neutralPose = HeadPose(dodgeX = 0f, dodgeY = 0f, pullBack = 0f)
    val punch = vm.createRandomPunch(DifficultyLevel.AMATEUR, neutralPose)
    assertTrue(vm.checkPunchHit(punch, neutralPose))
    val pulledBackPose = HeadPose(dodgeX = 0f, dodgeY = 0f, pullBack = 0.55f)
    assertFalse(vm.checkPunchHit(punch, pulledBackPose))
  }
}

package com.example.ui

import android.opengl.GLSurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.GameScreenState
import com.example.viewmodel.VrBoxingViewModel
import com.example.vr.VrBoxingGlRenderer

@Composable
fun VrStereoArenaScreen(
  viewModel: VrBoxingViewModel,
  modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  val glRenderer = remember(context) {
    VrBoxingGlRenderer(context) { viewModel.uiState.value }
  }
  val glSurfaceView = remember(context) {
    GLSurfaceView(context).apply {
      setEGLContextClientVersion(2)
      setRenderer(glRenderer)
      renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
    }
  }

  DisposableEffect(lifecycleOwner, glSurfaceView) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> glSurfaceView.onResume()
        Lifecycle.Event.ON_PAUSE -> glSurfaceView.onPause()
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      glSurfaceView.queueEvent { glRenderer.onDestroy() }
    }
  }

  BackHandler(enabled = uiState.screen != GameScreenState.MENU) {
    when (uiState.screen) {
      GameScreenState.PLAYING -> viewModel.pauseGame()
      GameScreenState.PAUSED, GameScreenState.GAME_OVER -> viewModel.returnToMenu()
      GameScreenState.MENU -> Unit
    }
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(Color.Black)
      .testTag("vr_stereo_arena_root")
      .semantics {
        contentDescription = "Стереоскопический 3D VR-симулятор боксёра"
      }
      .pointerInput(Unit) {
        detectDragGestures { change, dragAmount ->
          change.consume()
          viewModel.onManualDrag(
            deltaYawDeg = dragAmount.x * 0.14f,
            deltaPitchDeg = -dragAmount.y * 0.14f
          )
        }
      }
      .pointerInput(Unit) {
        detectTapGestures(
          onDoubleTap = { viewModel.triggerManualNodOrBack() },
          onLongPress = { viewModel.triggerManualShakeCancel() }
        )
      }
  ) {
    AndroidView(
      factory = { glSurfaceView },
      modifier = Modifier
        .fillMaxSize()
        .testTag("vr_stereo_canvas")
    )
  }
}

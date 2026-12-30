package com.aurum.app.ui

import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.OpeningTitle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import com.aurum.app.ui.theme.LocalReduceMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.depthmotion.DepthMotionScreen
import com.aurum.app.ui.camera.CameraScreen
import com.aurum.app.ui.collage.CarouselScreen
import com.aurum.app.ui.collage.CollageScreen
import com.aurum.app.ui.templates.TemplatesScreen
import com.aurum.app.ui.video.VideoEditorScreen
import com.aurum.app.ui.shell.OnboardingScreen
import com.aurum.app.ui.shell.ShellScreen
import com.aurum.app.ui.studio.StudioScreen
import com.aurum.app.ui.theme.LocalPalette

@Composable
fun AurumApp(model: AppViewModel) {
    // The system photo picker: no storage permission, and the user picks exactly what AURUM sees.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        model.onPhotoPicked(uri)
    }
    SideEffect {
        model.openPicker = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }

    BackHandler(enabled = model.screen != Screen.Shell && model.screen != Screen.Onboarding) { model.back() }

    val fade = motion<Float>()
    val reduce = LocalReduceMotion.current
    // Turned sideways, the camera cutout and the navigation buttons sit beside the
    // content: every screen keeps clear of them here and handles top and bottom itself.
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    Box(Modifier.fillMaxSize().background(LocalPalette.current.background).windowInsetsPadding(sides)) {
        AnimatedContent(
            targetState = model.screen,
            transitionSpec = {
                val opening = targetState != Screen.Shell && targetState != Screen.Onboarding
                if (reduce) {
                    fadeIn(fade) togetherWith fadeOut(fade)
                } else if (opening) {
                    (fadeIn(tween(420, easing = Curves.glide)) + slideInVertically(tween(900, easing = Curves.settle)) { it / 6 }) togetherWith
                        (fadeOut(tween(320)) + scaleOut(tween(900, easing = Curves.settle), targetScale = 0.93f))
                } else {
                    (fadeIn(tween(420, easing = Curves.glide)) + scaleIn(tween(900, easing = Curves.settle), initialScale = 0.93f)) togetherWith
                        (fadeOut(tween(260)) + slideOutVertically(tween(600, easing = Curves.glide)) { it / 8 })
                }
            },
            contentKey = { if (it is Screen.Video) "video-${it.draft?.id}" else it::class },
            label = "screen",
        ) { screen ->
            when (screen) {
                Screen.Onboarding -> OnboardingScreen(model)
                Screen.Shell -> ShellScreen(model)
                is Screen.Studio -> StudioScreen(model, screen.session)
                is Screen.Video -> VideoEditorScreen(model, screen.draft)
                Screen.Templates -> TemplatesScreen(model)
                Screen.Camera -> CameraScreen(model)
                is Screen.DepthMotion -> DepthMotionScreen(model, screen.session)
                is Screen.Collage -> CollageScreen(model, screen.session)
                is Screen.Carousel -> CarouselScreen(model, screen.session)
            }
        }
        OpeningTitle(model.container.brand.appName)
    }
}

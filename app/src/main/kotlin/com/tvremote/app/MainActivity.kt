package com.tvremote.app

import android.Manifest
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tvremote.app.ui.RemoteApp

/** Into the splash motion: the ball has flicked and all but stopped. */
private const val BALL_SETTLED_MILLIS = 1_815L

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<RemoteViewModel>()
    /** Null before Android 17, where nobody has to be asked. */
    private val permission = if (Build.VERSION.SDK_INT >= 37) Manifest.permission.ACCESS_LOCAL_NETWORK else null
    private var isAllowed by mutableStateOf(permission == null)
    private var isDenied by mutableStateOf(false)

    private val askForNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        isDenied = !granted
        startIfAllowed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition(::isBallMoving)
        super.onCreate(savedInstanceState)
        // The app is always dark, so the clock and battery have to stay light even in the phone's light mode.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            RemoteApp(
                state = state,
                viewModel = viewModel,
                isAllowed = isAllowed,
                isDenied = isDenied,
                onAskPermission = { permission?.let(askForNetwork::launch) },
                onOpenSettings = {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                },
            )
        }
    }

    /** Counted from the start of the process, so that only a cold start waits. Before Android 12 the picture is still. */
    private fun isBallMoving() = Build.VERSION.SDK_INT >= 31 && ValueAnimator.areAnimatorsEnabled() &&
        SystemClock.uptimeMillis() - Process.getStartUptimeMillis() < BALL_SETTLED_MILLIS

    override fun onStart() {
        super.onStart()
        startIfAllowed()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) viewModel.stop()
    }

    private fun startIfAllowed() {
        isAllowed = permission == null || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        if (isAllowed) {
            isDenied = false
            viewModel.start()
        }
    }
}

package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.AppScreen
import com.example.ui.ExperienceScreen
import com.example.ui.GroupLobbyScreen
import com.example.ui.GuidedSetupScreen
import com.example.ui.HomeScreen
import com.example.ui.PresencaViewModel
import com.example.ui.theme.PresencaOcultaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PresencaOcultaTheme {
                val vm: PresencaViewModel = viewModel()
                val uiState by vm.uiState.collectAsStateWithLifecycle()

                // Refresh headphone & battery status whenever user returns to the app
                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            vm.refreshSystemStatus()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                when (uiState.screen) {
                    AppScreen.HOME -> HomeScreen(
                        uiState = uiState,
                        onSelectIntensity = vm::setIntensity,
                        onStartSolo = vm::openSoloSetup,
                        onOpenGroup = vm::openGroupLobby,
                        onRefreshStatus = vm::refreshSystemStatus,
                    )
                    AppScreen.GUIDED_SETUP -> GuidedSetupScreen(
                        uiState = uiState,
                        onBack = vm::navigateHome,
                        onMicPermissionResult = vm::onMicPermissionResult,
                        onToggleEchoTest = vm::toggleEchoTest,
                        onPlaySpatialTest = vm::playSpatialTestPing,
                        onAddRoom = vm::addCalibratedRoom,
                        onRemoveRoom = vm::removeCalibratedRoom,
                        onSelectStartingRoom = vm::setStartingRoom,
                        onRefreshHeadphones = vm::refreshSystemStatus,
                        onBeginExperience = vm::beginSoloExperience,
                    )
                    AppScreen.GROUP_LOBBY -> GroupLobbyScreen(
                        uiState = uiState,
                        onBack = vm::navigateHome,
                        onAuthChanged = vm::onGroupAuthChanged,
                        onMicPermissionResult = vm::onMicPermissionResult,
                        onAliasChanged = vm::setUserAlias,
                        onCreateRoom = vm::createGroupRoom,
                        onJoinRoom = vm::joinGroupRoom,
                        onAddRoom = vm::addCalibratedRoom,
                        onRemoveRoom = vm::removeCalibratedRoom,
                        onStartRoomAsHost = vm::startGroupExperienceAsHost,
                        onLeaveRoom = vm::leaveGroupRoom,
                    )
                    AppScreen.EXPERIENCE -> ExperienceScreen(
                        torchRequestedOn = uiState.torchRequestedOn,
                        torchVisuallyLit = uiState.torchVisuallyLit,
                        onToggleFlashlight = vm::toggleFlashlight,
                        onSmoothExit = vm::requestSmoothExit,
                        onEmergencyExit = { vm.emergencyStop() },
                    )
                }
            }
        }
    }
}

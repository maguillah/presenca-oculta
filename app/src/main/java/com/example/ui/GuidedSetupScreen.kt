package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.HeadsetOff
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.SpatialAudioOff
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.model.SUGGESTED_EXTRA_ROOMS
import com.example.model.VoiceActivity

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuidedSetupScreen(
    uiState: PresencaUiState,
    onBack: () -> Unit,
    onMicPermissionResult: (Boolean) -> Unit,
    onToggleEchoTest: () -> Unit,
    onPlaySpatialTest: (String) -> Unit,
    onAddRoom: (String) -> Unit,
    onRemoveRoom: (String) -> Unit,
    onSelectStartingRoom: (String) -> Unit,
    onRefreshHeadphones: () -> Unit,
    onBeginExperience: () -> Unit,
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    var newRoomText by remember { mutableStateOf("") }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted -> onMicPermissionResult(granted) },
    )

    LaunchedEffect(Unit) {
        val hasMic = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        onMicPermissionResult(hasMic)
    }

    val headphonesOk = uiState.systemStatus.headphonesConnected

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Minimal top navigation bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 580.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("setup_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = colors.onBackground,
                )
            }
            Text(
                text = "Preparação",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onBackground,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .widthIn(max = 580.dp)
                .verticalScroll(scroll)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Coloque os fones, apague a luz do ambiente e confirme cada etapa abaixo.",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
            )

            // 1. Mandatory Headphone Gate
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = if (headphonesOk) colors.tertiaryContainer.copy(alpha = 0.5f) else colors.errorContainer.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, if (headphonesOk) colors.tertiary.copy(alpha = 0.5f) else colors.error.copy(alpha = 0.5f)),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(
                        imageVector = if (headphonesOk) Icons.Rounded.Headphones else Icons.Rounded.HeadsetOff,
                        contentDescription = null,
                        tint = if (headphonesOk) colors.tertiary else colors.error,
                        modifier = Modifier.size(28.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (headphonesOk) "Fone conectado" else "Fone obrigatório",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onBackground,
                        )
                        Text(
                            text = if (headphonesOk) {
                                "${uiState.systemStatus.headphoneLabel} pronto para áudio binaural."
                            } else {
                                "Coloque os fones de ouvido (cabo, USB ou Bluetooth) para liberar a entrada."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (!headphonesOk) {
                        OutlinedButton(
                            onClick = onRefreshHeadphones,
                            modifier = Modifier.testTag("refresh_headphones_button"),
                        ) {
                            Text("Checar")
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "OK",
                            tint = colors.tertiary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            // 2. Voice Return & Empty-Room Echo Test
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = colors.surfaceContainer,
                border = BorderStroke(1.dp, colors.outline),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Mic, null, tint = colors.primary, modifier = Modifier.size(22.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Ambiente real e eco da voz", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "O microfone lê o lugar onde você está (quarto, quintal, rua, trabalho) e projeta voz e ruídos reais em 3D. Nunca grava.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }

                    if (!uiState.micPermissionGranted) {
                        OutlinedButton(
                            onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("request_mic_button"),
                        ) {
                            Text("Permitir microfone")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onToggleEchoTest,
                            enabled = headphonesOk,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("toggle_echo_test_button"),
                        ) {
                            Icon(Icons.Rounded.GraphicEq, null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (uiState.micEchoTestActive) "Parar teste de eco" else "Testar minha voz com eco")
                        }

                        if (uiState.micEchoTestActive) {
                            val level = (uiState.liveVoiceRms * 4.5f).coerceIn(0f, 1f)
                            val activityLabel = when (uiState.liveVoiceActivity) {
                                VoiceActivity.SILENCE -> "Silêncio · a presença perde o rastro"
                                VoiceActivity.WHISPER -> "Sussurro · ela se aproxima devagar"
                                VoiceActivity.NORMAL -> "Voz normal · atenção despertada"
                                VoiceActivity.LOUD -> "Voz alta · som congela e atrai"
                            }
                            LinearProgressIndicator(
                                progress = { level },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                color = if (uiState.liveVoiceActivity == VoiceActivity.LOUD) colors.error else colors.primary,
                                trackColor = colors.surfaceContainerHighest,
                            )
                            Text(
                                text = activityLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 3. Spatial 3D & Head-Tracking Test
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = colors.surfaceContainer,
                border = BorderStroke(1.dp, colors.outline),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            if (headphonesOk) Icons.Rounded.SurroundSound else Icons.Rounded.SpatialAudioOff,
                            null,
                            tint = colors.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Teste espacial 3D", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Vire o celular enquanto ouve o som girar ao redor da cabeça.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "${uiState.headYawDeg.toInt()}°",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primary,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("LEFT" to "Esquerda", "BEHIND" to "Atrás", "RIGHT" to "Direita").forEach { (dir, label) ->
                            OutlinedButton(
                                onClick = { onPlaySpatialTest(dir) },
                                enabled = headphonesOk,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("spatial_test_${dir.lowercase()}"),
                            ) {
                                Text(label, maxLines = 1)
                            }
                        }
                    }
                }
            }

            // 4. Room Calibration
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = colors.surfaceContainer,
                border = BorderStroke(1.dp, colors.outline),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Ambientes do lugar", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Sem cenário fixo: marque onde você está agora. Ao mudar de ambiente, o anterior fica longe e abafado atrás de você e o novo vira a base da imersão.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        uiState.calibratedRoomNames.forEach { room ->
                            val isStart = uiState.startingRoom == room
                            Surface(
                                modifier = Modifier
                                    .clickable { onSelectStartingRoom(room) }
                                    .testTag("room_chip_${room.lowercase()}"),
                                shape = RoundedCornerShape(12.dp),
                                color = if (isStart) colors.primaryContainer else colors.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    if (isStart) colors.primary else colors.outline,
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = if (isStart) "$room (início)" else room,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (isStart) colors.onPrimaryContainer else colors.onBackground,
                                    )
                                    if (uiState.calibratedRoomNames.size > 2) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remover $room",
                                            tint = colors.onSurfaceVariant,
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clickable { onRemoveRoom(room) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (uiState.calibratedRoomNames.size < 8) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = newRoomText,
                                onValueChange = { newRoomText = it.take(24) },
                                placeholder = { Text("Outro cômodo...") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("new_room_input"),
                            )
                            IconButton(
                                onClick = {
                                    onAddRoom(newRoomText)
                                    newRoomText = ""
                                },
                                modifier = Modifier.testTag("add_room_button"),
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = "Adicionar cômodo", tint = colors.primary)
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SUGGESTED_EXTRA_ROOMS
                                .filter { extra -> uiState.calibratedRoomNames.none { it.equals(extra, true) } }
                                .take(4)
                                .forEach { extra ->
                                    Surface(
                                        modifier = Modifier.clickable { onAddRoom(extra) },
                                        shape = RoundedCornerShape(50),
                                        color = colors.surfaceContainerHighest,
                                    ) {
                                        Text(
                                            text = "+ $extra",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                        }
                    }
                }
            }

            // 5. Battery & Safety Gestures Summary
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = colors.surfaceContainer,
                border = BorderStroke(1.dp, colors.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.FlashlightOn, null, tint = colors.secondary, modifier = Modifier.size(18.dp))
                        Text("Durante a tela preta", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "• Toque no botão discreto embaixo para ligar a lanterna real (ela falha se a presença chegar perto).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        "• Botão Voltar encerra devagar, afastando o som sem susto.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        "• Segure qualquer ponto da tela por 3 segundos para saída de emergência imediata.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    if (uiState.systemStatus.isLowBattery) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Icon(Icons.Rounded.BatteryAlert, null, tint = colors.error, modifier = Modifier.size(16.dp))
                            Text(
                                "Bateria em ${uiState.systemStatus.batteryPercent}% — considere conectar ao carregador.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.error,
                            )
                        }
                    }
                }
            }

            if (uiState.lastNotice != null) {
                Text(
                    text = uiState.lastNotice,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.error,
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
        }

        // Bottom primary action pinned above gesture bar
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.background,
            tonalElevation = 0.dp,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 580.dp)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Button(
                    onClick = onBeginExperience,
                    enabled = headphonesOk,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .testTag("enter_darkness_button"),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.onBackground,
                        contentColor = colors.background,
                        disabledContainerColor = colors.surfaceContainerHigh,
                        disabledContentColor = colors.onSurfaceVariant,
                    ),
                ) {
                    Text(
                        text = if (headphonesOk) "Apagar a tela e entrar" else "Conecte os fones para começar",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
    }
}

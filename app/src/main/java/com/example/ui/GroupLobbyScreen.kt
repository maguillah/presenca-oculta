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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.HeadsetOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import com.example.R
import com.example.auth.launchGoogleSignIn
import com.example.auth.signOutGroupAccount

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroupLobbyScreen(
    uiState: PresencaUiState,
    onBack: () -> Unit,
    onAuthChanged: () -> Unit,
    onMicPermissionResult: (Boolean) -> Unit,
    onAliasChanged: (String) -> Unit,
    onCreateRoom: () -> Unit,
    onJoinRoom: (String) -> Unit,
    onAddRoom: (String) -> Unit,
    onRemoveRoom: (String) -> Unit,
    onStartRoomAsHost: () -> Unit,
    onLeaveRoom: () -> Unit,
) {
    BackHandler {
        if (uiState.groupRoom != null) onLeaveRoom() else onBack()
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()

    var joinCode by remember { mutableStateOf("") }
    var newRoomName by remember { mutableStateOf("") }
    var authLoading by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    var copiedFeedback by remember { mutableStateOf(false) }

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

    val activeRoom = uiState.groupRoom
    val isSignedIn = !uiState.currentUid.isNullOrBlank()
    val isHost = activeRoom != null && activeRoom.hostUid == uiState.currentUid
    val headphonesOk = uiState.systemStatus.headphonesConnected

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 580.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { if (activeRoom != null) onLeaveRoom() else onBack() },
                modifier = Modifier.testTag("group_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = colors.onBackground,
                )
            }
            Text(
                text = "Modo em Grupo",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onBackground,
                modifier = Modifier.weight(1f),
            )
            if (isSignedIn && activeRoom == null) {
                OutlinedButton(
                    onClick = { signOutGroupAccount(credentialManager, scope) { onAuthChanged() } },
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .testTag("group_signout_button"),
                ) {
                    Text("Sair")
                }
            }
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
            // Headphone warning banner
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = if (headphonesOk) colors.tertiaryContainer.copy(alpha = 0.45f) else colors.errorContainer.copy(alpha = 0.6f),
                border = BorderStroke(1.dp, if (headphonesOk) colors.tertiary.copy(alpha = 0.4f) else colors.error.copy(alpha = 0.4f)),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        if (headphonesOk) Icons.Rounded.Headphones else Icons.Rounded.HeadsetOff,
                        contentDescription = null,
                        tint = if (headphonesOk) colors.tertiary else colors.error,
                    )
                    Text(
                        text = if (headphonesOk) {
                            "${uiState.systemStatus.headphoneLabel} conectado."
                        } else {
                            "Coloque os fones de ouvido antes de criar ou entrar na sala."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onBackground,
                    )
                }
            }

            if (uiState.groupOfflineFallback) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = colors.errorContainer.copy(alpha = 0.65f),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.CloudOff, null, tint = colors.error)
                        Text(
                            "Sem conexão com o Firebase. Continuando localmente até reconectar.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onBackground,
                        )
                    }
                }
            }

            if (!isSignedIn) {
                // Auth card ONLY for Group Mode (Solo Mode needs NO login!)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surfaceContainer,
                    border = BorderStroke(1.dp, colors.outline),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.Security, null, tint = colors.primary)
                            Text("Sincronização gratuita da sala", style = MaterialTheme.typography.titleLarge)
                        }
                        Text(
                            "No modo em grupo, conecte sua conta Google apenas para sincronizar a sala em tempo real pelo plano gratuito do Firebase. Nenhuma voz é enviada ou gravada no servidor — o áudio entre amigos circula direto no Wi-Fi local.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                        Text(
                            "Quer entrar direto sem conta? Volte e escolha o Modo Solo.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.primary,
                        )
                        if (authError != null) {
                            Text(authError.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = colors.error)
                        }
                        Button(
                            onClick = {
                                authLoading = true
                                authError = null
                                launchGoogleSignIn(
                                    context = context,
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    onSuccess = {
                                        authLoading = false
                                        onAuthChanged()
                                    },
                                    onCancelled = { authLoading = false },
                                    onError = { msg ->
                                        authLoading = false
                                        authError = msg
                                    },
                                )
                            },
                            enabled = !authLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("google_signin_group_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.onBackground,
                                contentColor = colors.background,
                            ),
                        ) {
                            if (authLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.background,
                                )
                            } else {
                                Text("Entrar com Google", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            } else if (activeRoom == null) {
                // Create or join room
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surfaceContainer,
                    border = BorderStroke(1.dp, colors.outline),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Seu apelido na sala", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = uiState.userAlias,
                            onValueChange = onAliasChanged,
                            placeholder = { Text("Ex.: Ana, Leo, Lucas") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("group_alias_input"),
                        )

                        if (!uiState.micPermissionGranted) {
                            OutlinedButton(
                                onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("group_mic_button"),
                            ) {
                                Text("Permitir microfone para voz por distância")
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Wifi, null, tint = colors.primary, modifier = Modifier.size(16.dp))
                            Text(
                                text = if (uiState.localLanIp.isNotBlank()) {
                                    "Voz local pronta na rede Wi-Fi (${uiState.localLanIp})"
                                } else {
                                    "Conectem todos no mesmo Wi-Fi para voz direta em tempo real."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }

                        Button(
                            onClick = onCreateRoom,
                            enabled = headphonesOk && !uiState.groupLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("create_room_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.onBackground,
                                contentColor = colors.background,
                            ),
                        ) {
                            if (uiState.groupLoading) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.background)
                            } else {
                                Text("Criar nova sala", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surfaceContainer,
                    border = BorderStroke(1.dp, colors.outline),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Entrar com código", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = joinCode,
                            onValueChange = { joinCode = it.uppercase().filter(Char::isLetterOrDigit).take(6) },
                            placeholder = { Text("Ex.: OCU742") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("join_room_code_input"),
                        )
                        OutlinedButton(
                            onClick = { onJoinRoom(joinCode) },
                            enabled = headphonesOk && joinCode.length == 6 && !uiState.groupLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("join_room_button"),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text("Entrar na sala")
                        }
                    }
                }

                if (uiState.groupError != null) {
                    Text(
                        text = uiState.groupError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.error,
                    )
                }
            } else {
                // Active Lobby Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = colors.surfaceContainer,
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f)),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "CÓDIGO DA SALA",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                        Text(
                            text = activeRoom.code,
                            style = MaterialTheme.typography.displaySmall.copy(fontFamily = com.example.ui.theme.JetBrainsMonoFamily),
                            color = colors.onBackground,
                        )
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(activeRoom.code))
                                copiedFeedback = true
                            },
                            modifier = Modifier.testTag("copy_room_code_button"),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (copiedFeedback) "Código copiado" else "Copiar código")
                        }
                    }
                }

                // Connected friends
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surfaceContainer,
                    border = BorderStroke(1.dp, colors.outline),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Pessoas na sala (${activeRoom.memberUids.size}/8)",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        activeRoom.memberData.forEach { (uid, m) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.surfaceContainerHigh, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column {
                                    Text(
                                        text = if (uid == activeRoom.hostUid) "${m.alias} · anfitrião" else m.alias,
                                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                    )
                                    Text(
                                        text = "Cômodo inicial: ${m.roomName}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                                if (m.torchOn) {
                                    Icon(Icons.Rounded.FlashlightOn, "Lanterna ligada", tint = colors.secondary, modifier = Modifier.size(18.dp))
                                } else {
                                    Icon(Icons.Rounded.Headphones, "Pronto", tint = colors.tertiary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                // Synchronized calibrated rooms
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surfaceContainer,
                    border = BorderStroke(1.dp, colors.outline),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Cômodos calibrados", style = MaterialTheme.typography.titleMedium)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            activeRoom.roomNames.forEach { room ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = colors.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, colors.outline),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(room, style = MaterialTheme.typography.labelLarge)
                                        if (isHost && activeRoom.roomNames.size > 2) {
                                            Icon(
                                                Icons.Rounded.Close,
                                                contentDescription = "Remover $room",
                                                tint = colors.onSurfaceVariant,
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .clickable { onRemoveRoom(room) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (isHost && activeRoom.roomNames.size < 8) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = newRoomName,
                                    onValueChange = { newRoomName = it.take(24) },
                                    placeholder = { Text("Adicionar cômodo...") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = {
                                        onAddRoom(newRoomName)
                                        newRoomName = ""
                                    },
                                ) {
                                    Icon(Icons.Rounded.Add, "Adicionar", tint = colors.primary)
                                }
                            }
                        }
                    }
                }

                if (uiState.groupError != null) {
                    Text(uiState.groupError, style = MaterialTheme.typography.bodyMedium, color = colors.error)
                }

                Spacer(modifier = Modifier.height(6.dp))

                if (isHost) {
                    Button(
                        onClick = onStartRoomAsHost,
                        enabled = headphonesOk && !uiState.groupLoading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .testTag("start_group_button"),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.onBackground,
                            contentColor = colors.background,
                        ),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "Iniciar todos juntos",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                } else {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = colors.surfaceContainerHigh,
                    ) {
                        Box(
                            modifier = Modifier.padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "Aguardando o anfitrião iniciar todos no mesmo segundo...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

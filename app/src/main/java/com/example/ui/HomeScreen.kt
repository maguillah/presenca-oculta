package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.HeadsetOff
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.model.IntensityLevel

@Composable
fun HomeScreen(
    uiState: PresencaUiState,
    onSelectIntensity: (IntensityLevel) -> Unit,
    onStartSolo: () -> Unit,
    onOpenGroup: () -> Unit,
    onRefreshStatus: () -> Unit,
) {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_home_hero_1798744307116)
    } else null

    val scroll = rememberScrollState()
    val colors = MaterialTheme.colorScheme
    val status = uiState.systemStatus

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        // Atmospheric full-bleed corridor hero dissolving into obsidian darkness
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f),
        ) {
            AsyncImage(
                model = R.drawable.img_home_hero_1798744307116,
                contentDescription = stringResource(R.string.cd_hero_corridor),
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to colors.background.copy(alpha = 0.25f),
                            0.55f to colors.background.copy(alpha = 0.55f),
                            1.0f to colors.background,
                        )
                    ),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .navigationBarsPadding()
                .verticalScroll(scroll)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
            ) {
                Spacer(modifier = Modifier.height(128.dp))

                // Subtle live hardware status row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusBadge(
                        text = if (status.headphonesConnected) status.headphoneLabel else "Sem fone",
                        icon = if (status.headphonesConnected) Icons.Rounded.Headphones else Icons.Rounded.HeadsetOff,
                        containerColor = if (status.headphonesConnected) colors.tertiaryContainer else colors.errorContainer,
                        contentColor = if (status.headphonesConnected) colors.tertiary else colors.error,
                        onClick = onRefreshStatus,
                    )

                    if (status.isLateNight) {
                        StatusBadge(
                            text = "Madrugada · Mais pesado",
                            icon = Icons.Rounded.NightsStay,
                            containerColor = colors.surfaceContainerHigh,
                            contentColor = colors.secondary,
                            onClick = null,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displayLarge,
                    color = colors.onBackground,
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = stringResource(R.string.home_tagline),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                )

                AnimatedVisibility(visible = status.isLowBattery, enter = fadeIn()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 18.dp),
                        color = colors.errorContainer.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.error.copy(alpha = 0.35f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BatteryAlert,
                                contentDescription = stringResource(R.string.cd_low_battery),
                                tint = colors.error,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "Bateria baixa (${status.batteryPercent}%). Áudio 3D, microfone e sincronização consomem energia.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onBackground,
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = uiState.lastNotice != null, enter = fadeIn()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp),
                        color = colors.surfaceContainerHigh,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.outline),
                    ) {
                        Text(
                            text = uiState.lastNotice.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.secondary,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(28.dp))

                Text(
                    text = "INTENSIDADE",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IntensityLevel.entries.forEach { level ->
                        val selected = uiState.intensity == level
                        val shape = RoundedCornerShape(14.dp)
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .clip(shape)
                                .border(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) colors.primary else colors.outline,
                                    shape = shape,
                                )
                                .clickable { onSelectIntensity(level) }
                                .testTag("intensity_${level.name.lowercase()}"),
                            color = if (selected) colors.primaryContainer.copy(alpha = 0.55f) else colors.surfaceContainer,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = level.labelPt,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = uiState.intensity.descriptionPt,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant.copy(alpha = 0.85f),
                )

                Spacer(modifier = Modifier.height(30.dp))

                Button(
                    onClick = onStartSolo,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .testTag("start_solo_button"),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.onBackground,
                        contentColor = colors.background,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.action_solo_mode),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedButton(
                    onClick = onOpenGroup,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("open_group_button"),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colors.outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onBackground),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Groups,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.action_group_mode),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                Spacer(modifier = Modifier.height(26.dp))

                // Subtle session memory acknowledgment if returning user
                if (uiState.sessionMemory.totalSessions > 0) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = colors.surfaceContainer.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, colors.outlineVariant),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "MEMÓRIA ATIVA",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.primary,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            val spot = uiState.sessionMemory.mostFrequentHidingRoom
                            Text(
                                text = if (spot != null) {
                                    "Sessão ${uiState.sessionMemory.totalSessions + 1} · A presença lembra do seu silêncio em \"$spot\"."
                                } else {
                                    "Sessão ${uiState.sessionMemory.totalSessions + 1} · Cada noite reage de forma diferente."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.home_privacy_footer),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun StatusBadge(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    containerColor: Color,
    contentColor: Color,
    onClick: (() -> Unit)?,
) {
    val modifier = if (onClick != null) {
        Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
    } else {
        Modifier.clip(RoundedCornerShape(50))
    }
    Surface(
        modifier = modifier,
        color = containerColor.copy(alpha = 0.86f),
        shape = RoundedCornerShape(50),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
            )
        }
    }
}

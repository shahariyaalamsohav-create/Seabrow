package tech.xvanturing.freeproxy.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.HowToReg
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.ui.components.ResponsiveContainer
import tech.xvanturing.freeproxy.ui.theme.ConnectedGreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MToolHubScreen(
    contentPadding: PaddingValues,
    onOpenCUser: () -> Unit,
    onOpenLive: () -> Unit,
    onOpenNotepad: () -> Unit,
    onOpenRPassword: () -> Unit,
) {
    ResponsiveContainer {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Build,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.mtool_title),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = contentPadding.calculateBottomPadding() + 28.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(key = "subtitle") {
                    Text(
                        text = stringResource(R.string.mtool_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Section 1: FBTOOL -> C-USER, LIVE
                item(key = "fbtool_section") {
                    MToolCategoryCard(
                        sectionTitle = stringResource(R.string.mtool_section_fbtool),
                        accentColor = MaterialTheme.colorScheme.primary,
                    ) {
                        MToolItemRow(
                            title = stringResource(R.string.mtool_cuser_title),
                            subtitle = stringResource(R.string.mtool_cuser_subtitle),
                            icon = Icons.Rounded.Cookie,
                            accentColor = MaterialTheme.colorScheme.primary,
                            testTag = "mtool_btn_cuser",
                            onClick = onOpenCUser,
                        )
                        Spacer(Modifier.height(10.dp))
                        MToolItemRow(
                            title = stringResource(R.string.mtool_live_title),
                            subtitle = stringResource(R.string.mtool_live_subtitle),
                            icon = Icons.Rounded.HowToReg,
                            accentColor = ConnectedGreen,
                            testTag = "mtool_btn_live",
                            onClick = onOpenLive,
                        )
                    }
                }

                // Section 2: OTOOL -> NOTEPAD, RPASSWARD
                item(key = "otool_section") {
                    MToolCategoryCard(
                        sectionTitle = stringResource(R.string.mtool_section_otool),
                        accentColor = MaterialTheme.colorScheme.tertiary,
                    ) {
                        MToolItemRow(
                            title = stringResource(R.string.mtool_notepad_title),
                            subtitle = stringResource(R.string.mtool_notepad_subtitle),
                            icon = Icons.Rounded.Description,
                            accentColor = MaterialTheme.colorScheme.tertiary,
                            testTag = "mtool_btn_notepad",
                            onClick = onOpenNotepad,
                        )
                        Spacer(Modifier.height(10.dp))
                        MToolItemRow(
                            title = stringResource(R.string.mtool_rpassword_title),
                            subtitle = stringResource(R.string.mtool_rpassword_subtitle),
                            icon = Icons.Rounded.Password,
                            accentColor = ConnectedGreen,
                            testTag = "mtool_btn_rpassword",
                            onClick = onOpenRPassword,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MToolCategoryCard(
    sectionTitle: String,
    accentColor: Color,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accentColor.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = sectionTitle,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun MToolItemRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = accentColor.copy(alpha = 0.16f),
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = accentColor,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

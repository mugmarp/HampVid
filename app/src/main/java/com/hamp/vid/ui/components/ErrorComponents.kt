package com.hamp.vid.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PlayDisabled
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SyncProblem
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hamp.vid.R
import com.hamp.vid.domain.ErrorCategory
import com.hamp.vid.domain.UserFacingError
import com.hamp.vid.ui.theme.HampVidSemantic
import kotlinx.coroutines.delay

/**
 * Reusable error card showing a friendly title and recovery message first,
 * with technical details hidden behind a tap-to-expand toggle and Copy action.
 */
@Composable
fun FriendlyErrorCard(
    error: UserFacingError,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onRetry: (() -> Unit)? = null,
    primaryActionLabel: String? = null,
    onPrimaryAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    initiallyExpanded: Boolean = false,
    testTagPrefix: String = "error"
) {
    var expanded by rememberSaveable(error.title, error.rawCode, error.technicalDetails?.hashCode()) {
        mutableStateOf(initiallyExpanded)
    }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "error_details_chevron"
    )
    val effectivePrimaryLabel = primaryActionLabel
        ?: error.actionLabel
        ?: stringResource(R.string.action_try_again)
    val effectivePrimaryAction = onPrimaryAction ?: onRetry
    val showPrimaryAction = effectivePrimaryAction != null && (onPrimaryAction != null || error.isRetryable)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(if (compact) 34.dp else 40.dp)
                        .clip(CircleShape)
                        .background(HampVidSemantic.colors.destructiveSoftBg)
                        .border(0.5.dp, HampVidSemantic.colors.destructiveSoftBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = errorIconFor(error.category),
                        contentDescription = null,
                        tint = HampVidSemantic.colors.destructiveText,
                        modifier = Modifier.size(if (compact) 18.dp else 20.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = error.title,
                        style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = error.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp
                    )
                }
            }

            if (showPrimaryAction || (secondaryActionLabel != null && onSecondaryAction != null)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (effectivePrimaryAction != null && (onPrimaryAction != null || error.isRetryable)) {
                        Button(
                            onClick = effectivePrimaryAction,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("${testTagPrefix}_primary_button")
                        ) {
                            if (onPrimaryAction == null) {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(
                                text = effectivePrimaryLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (secondaryActionLabel != null && onSecondaryAction != null) {
                        OutlinedButton(
                            onClick = onSecondaryAction,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("${testTagPrefix}_secondary_button")
                        ) {
                            Text(
                                text = secondaryActionLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (error.hasTechnicalDetails) {
                TextButton(
                    onClick = { expanded = !expanded },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("${testTagPrefix}_toggle_details_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = HampVidSemantic.colors.foregroundMuted,
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(chevronRotation)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(
                            if (expanded) R.string.error_technical_details_hide
                            else R.string.error_technical_details_show
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                }

                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    TechnicalDetailsPanel(
                        error = error,
                        testTagPrefix = testTagPrefix
                    )
                }
            }
        }
    }
}

@Composable
private fun TechnicalDetailsPanel(
    error: UserFacingError,
    testTagPrefix: String
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(2000L)
            copied = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .padding(12.dp)
            .testTag("${testTagPrefix}_details_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!error.rawCode.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = stringResource(R.string.error_code_label, error.rawCode),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(1.dp))
            }

            TextButton(
                onClick = {
                    copyErrorToClipboard(context, error.copyableReport())
                    copied = true
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("${testTagPrefix}_copy_details_button")
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    tint = if (copied) HampVidSemantic.colors.success else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(
                        if (copied) R.string.error_copied_feedback
                        else R.string.error_action_copy_details
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (copied) HampVidSemantic.colors.success else MaterialTheme.colorScheme.primary
                )
            }
        }

        if (!error.technicalDetails.isNullOrBlank()) {
            SelectionContainer {
                Text(
                    text = error.technicalDetails,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    ),
                    color = HampVidSemantic.colors.foregroundMuted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                )
            }
        }
    }
}

/**
 * Bottom sheet displayed when the user taps "Details" on a friendly error snackbar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TechnicalDetailsSheet(
    error: UserFacingError,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.error_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            FriendlyErrorCard(
                error = error,
                compact = true,
                initiallyExpanded = true,
                onRetry = null,
                testTagPrefix = "error_sheet"
            )
        }
    }
}

/**
 * Coordinates showing a friendly snackbar with an optional "Details" button
 * that opens [TechnicalDetailsSheet] for the tapped error.
 */
@Stable
class ErrorSnackbarController(
    val snackbarHostState: SnackbarHostState,
    private val defaultDetailsLabel: String = "Details"
) {
    var activeError by mutableStateOf<UserFacingError?>(null)
        private set

    suspend fun show(
        error: UserFacingError,
        detailsLabel: String = defaultDetailsLabel,
        duration: SnackbarDuration = SnackbarDuration.Long
    ) {
        val snackbarMessage = error.message.ifBlank { error.title }
        val result = snackbarHostState.showSnackbar(
            message = snackbarMessage,
            actionLabel = if (error.hasTechnicalDetails) detailsLabel else null,
            duration = duration
        )
        if (result == SnackbarResult.ActionPerformed && error.hasTechnicalDetails) {
            activeError = error
        }
    }

    fun dismissDetails() {
        activeError = null
    }
}

@Composable
fun rememberErrorSnackbarController(
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
): ErrorSnackbarController {
    val detailsLabel = stringResource(R.string.error_action_details)
    return remember(snackbarHostState, detailsLabel) {
        ErrorSnackbarController(snackbarHostState, defaultDetailsLabel = detailsLabel)
    }
}

@Composable
fun ErrorDetailsSheetHost(controller: ErrorSnackbarController) {
    val error = controller.activeError
    if (error != null) {
        TechnicalDetailsSheet(
            error = error,
            onDismiss = { controller.dismissDetails() }
        )
    }
}

fun looksLikeErrorMessage(msg: String): Boolean {
    val trimmed = msg.trim()
    if (trimmed.startsWith("{") && trimmed.endsWith("}")) return true
    val lower = trimmed.lowercase()
    return lower.contains("failed") ||
        lower.contains("could not") ||
        lower.contains("couldn't") ||
        lower.contains("couldn’t") ||
        lower.contains("error") ||
        lower.contains("expired") ||
        lower.contains("quota") ||
        lower.contains("permission") ||
        lower.contains("exception") ||
        lower.contains("http ") ||
        lower.contains("timed out") ||
        lower.contains("not a bot") ||
        lower.contains("unavailable") ||
        lower.contains("no space") ||
        lower.contains("not found") ||
        lower.contains("invalid") ||
        lower.contains("blocked") ||
        lower.contains("denied") ||
        lower.contains("offline") ||
        lower.contains("unreachable")
}

private fun errorIconFor(category: ErrorCategory): ImageVector = when (category) {
    ErrorCategory.NETWORK -> Icons.Outlined.WifiOff
    ErrorCategory.VERIFICATION -> Icons.Outlined.Shield
    ErrorCategory.AUTH -> Icons.Outlined.Lock
    ErrorCategory.QUOTA -> Icons.Outlined.Speed
    ErrorCategory.PERMISSION -> Icons.Outlined.Lock
    ErrorCategory.STORAGE -> Icons.Outlined.Storage
    ErrorCategory.PLAYBACK -> Icons.Outlined.PlayDisabled
    ErrorCategory.NOT_FOUND -> Icons.Outlined.CloudOff
    ErrorCategory.SYNC -> Icons.Outlined.SyncProblem
    ErrorCategory.BACKUP -> Icons.Outlined.Storage
    ErrorCategory.UNKNOWN -> Icons.Outlined.ErrorOutline
}

private fun copyErrorToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("HampVid Error Details", text))
}

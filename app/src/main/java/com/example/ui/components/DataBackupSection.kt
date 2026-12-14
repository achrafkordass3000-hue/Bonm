package com.example.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.AutofillType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.util.VaultSnapshotReason
import com.example.network.SupabaseSyncService
import com.example.ui.SupabaseSyncUiState
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.util.CloudBackupCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private object BackupDateFormats {
    private val shortMonthTime = ThreadLocal.withInitial {
        SimpleDateFormat("MMM d, HH:mm", Locale.US)
    }
    private val fullMonthTime = ThreadLocal.withInitial {
        SimpleDateFormat("MMM d, yyyy • HH:mm", Locale.US)
    }
    private val fileStamp = ThreadLocal.withInitial {
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    }

    fun formatShort(ms: Long): String = shortMonthTime.get()?.format(Date(ms)).orEmpty()
    fun formatSnapshot(ms: Long): String = fullMonthTime.get()?.format(Date(ms)).orEmpty()
    fun formatFileTimestamp(nowMs: Long = System.currentTimeMillis()): String =
        fileStamp.get()?.format(Date(nowMs)).orEmpty()
}

/**
 * Account & Local Backup section built in the flat matte monochrome Settings design system:
 * - Zero glows, zero gradients, zero accent tints on Sign In / Sign Up cards
 * - Critically-damped NoBouncy expansion animations for mode changes, status messages, and verification cards
 * - Cloud Vault sync, Restore History snapshots, 2-step deletion safeguards, and Local JSON Export/Import
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DataBackupSection(
    onExportJson: suspend () -> String,
    onImportJson: suspend (String) -> Result<Int>,
    onExportBytes: (suspend () -> ByteArray)? = null,
    onImportBytes: (suspend (ByteArray) -> Result<Int>)? = null,
    supabaseSyncState: SupabaseSyncUiState = SupabaseSyncUiState(),
    onSupabaseSignIn: (String, String) -> Unit = { _, _ -> },
    onSupabaseSignUp: (String, String, String) -> Unit = { _, _, _ -> },
    onSupabaseVerifyOtp: (String, String) -> Unit = { _, _ -> },
    onSupabaseResendConfirmation: (String) -> Unit = {},
    onSupabaseDismissConfirmation: () -> Unit = {},
    onClearSupabaseStatus: () -> Unit = {},
    onSupabaseSignOut: () -> Unit = {},
    onUpdateSupabaseAvatarProfile: (String, Float, Float, Float) -> Unit = { _, _, _, _ -> },
    onUpdateSupabaseProfileMedia: (String, Float, Float, Float, String, Float, Float, Float) -> Unit = { avatarUrl, ax, ay, az, _, _, _, _ ->
        onUpdateSupabaseAvatarProfile(avatarUrl, ax, ay, az)
    },
    onVerifySupabasePassword: suspend (String) -> Result<Unit> = { Result.success(Unit) },
    onDeleteSupabaseAccount: (String) -> Unit = {},
    onSupabaseSyncNow: () -> Unit = {},
    onSupabaseRestoreNow: () -> Unit = {},
    onToggleSupabaseAutoSync: (Boolean) -> Unit = {},
    onRefreshBackupEstimate: () -> Unit = {},
    onRetryCloudVerification: () -> Unit = {},
    onResolveConflictSmartMerge: () -> Unit = {},
    onResolveConflictRestore: () -> Unit = {},
    onResolveConflictOverwrite: () -> Unit = {},
    onDismissConflictPrompt: () -> Unit = {},
    onCreateManualSnapshot: () -> Unit = {},
    onRestoreSnapshot: (String, Boolean) -> Unit = { _, _ -> },
    onDeleteSnapshot: (String) -> Unit = {},
    openRestoreHistoryRequest: Boolean = false,
    onOpenRestoreHistoryHandled: () -> Unit = {},
    onBeforeExternalActivityLaunch: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = rememberSettingsColors()
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val clipboardManager = LocalClipboardManager.current

    var pendingExportData by remember { mutableStateOf("") }
    var pendingExportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    var exportStatusMessage by remember { mutableStateOf<String?>(null) }
    var isExportError by remember { mutableStateOf(false) }

    var isImporting by remember { mutableStateOf(false) }
    var importStatusMessage by remember { mutableStateOf<String?>(null) }
    var isImportError by remember { mutableStateOf(false) }

    // Supabase Auth Form State
    var isSignUpMode by remember { mutableStateOf(false) }
    var pendingAutofillCommit by remember { mutableStateOf(false) }
    var identifierInput by remember { mutableStateOf("") }
    var signupUsernameInput by remember { mutableStateOf("") }
    var emailInput by remember { mutableStateOf(supabaseSyncState.pendingConfirmationEmail) }
    var passwordInput by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var otpCodeInput by remember { mutableStateOf("") }

    // Dialog states
    var showSignOutConfirmDialog by remember { mutableStateOf(false) }
    var showSnapshotsDialog by remember { mutableStateOf(false) }
    var showHistorySqlDialog by remember { mutableStateOf(false) }
    var sqlCopiedFeedback by remember { mutableStateOf(false) }

    // Live username availability state during Sign Up
    var isCheckingUsernameAvailability by remember { mutableStateOf(false) }
    var isUsernameAvailable by remember { mutableStateOf<Boolean?>(null) }

    // Profile & Background Editor BottomSheet State
    var showProfileEditorSheet by remember { mutableStateOf(false) }

    // 2-Step Account Deletion Dialog State
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var deleteDialogStep by remember { mutableIntStateOf(1) }
    var deletePasswordInput by remember { mutableStateOf("") }
    var showDeletePassword by remember { mutableStateOf(false) }
    var isVerifyingDeletePassword by remember { mutableStateOf(false) }
    var deletePasswordError by remember { mutableStateOf<String?>(null) }
    var deleteCountdownSeconds by remember { mutableIntStateOf(5) }

    val cleanSavedAvatarUrl = supabaseSyncState.avatarUrl.trim()

    LaunchedEffect(isSignUpMode) {
        if (isSignUpMode) {
            pendingAutofillCommit = false
            cancelPlatformAutofillSession(context)
        }
    }

    LaunchedEffect(
        pendingAutofillCommit,
        supabaseSyncState.isLoadingAuth,
        supabaseSyncState.isAuthenticated,
        supabaseSyncState.isError,
        supabaseSyncState.awaitingEmailConfirmation
    ) {
        if (!pendingAutofillCommit || supabaseSyncState.isLoadingAuth) return@LaunchedEffect
        when {
            supabaseSyncState.isAuthenticated -> {
                pendingAutofillCommit = false
                commitPlatformAutofillSession(context)
            }
            supabaseSyncState.isError || supabaseSyncState.awaitingEmailConfirmation -> {
                pendingAutofillCommit = false
            }
        }
    }

    LaunchedEffect(supabaseSyncState.pendingConfirmationEmail) {
        if (supabaseSyncState.pendingConfirmationEmail.isNotBlank() && emailInput.isBlank()) {
            emailInput = supabaseSyncState.pendingConfirmationEmail
        }
    }

    LaunchedEffect(supabaseSyncState.isAuthenticated) {
        if (supabaseSyncState.isAuthenticated) {
            passwordInput = ""
            otpCodeInput = ""
            signupUsernameInput = ""
            isUsernameAvailable = null
            showPassword = false
        } else {
            showSignOutConfirmDialog = false
            showSnapshotsDialog = false
            showProfileEditorSheet = false
            showDeleteAccountDialog = false
        }
    }

    LaunchedEffect(openRestoreHistoryRequest) {
        if (openRestoreHistoryRequest) {
            if (supabaseSyncState.isAuthenticated) {
                showSnapshotsDialog = true
            }
            onOpenRestoreHistoryHandled()
        }
    }

    LaunchedEffect(isSignUpMode, signupUsernameInput) {
        if (!isSignUpMode) {
            isCheckingUsernameAvailability = false
            isUsernameAvailable = null
            return@LaunchedEffect
        }
        val clean = SupabaseSyncService.sanitizeUsername(signupUsernameInput)
        if (clean == null) {
            isCheckingUsernameAvailability = false
            isUsernameAvailable = null
            return@LaunchedEffect
        }
        isCheckingUsernameAvailability = true
        isUsernameAvailable = null
        delay(450L)
        coroutineContext.ensureActive()
        val res = SupabaseSyncService.isUsernameAvailable(
            projectUrl = supabaseSyncState.projectUrl,
            apiKey = supabaseSyncState.publishableKey,
            username = clean
        )
        coroutineContext.ensureActive()
        isCheckingUsernameAvailability = false
        isUsernameAvailable = res.getOrNull()
    }

    LaunchedEffect(showDeleteAccountDialog, deleteDialogStep) {
        if (showDeleteAccountDialog && deleteDialogStep == 2) {
            deleteCountdownSeconds = 5
            while (deleteCountdownSeconds > 0) {
                delay(1000L)
                deleteCountdownSeconds -= 1
            }
        }
    }

    // SAF CreateDocument Launcher for Export (binary GZIP when available, JSON text fallback)
    val exportMimeType = if (onExportBytes != null) "application/gzip" else "application/json"
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(exportMimeType)
    ) { uri ->
        if (uri == null) {
            pendingExportData = ""
            pendingExportBytes = null
            isExporting = false
            return@rememberLauncherForActivityResult
        }
        val cachedBytes = pendingExportBytes
        val cachedJson = pendingExportData
        coroutineScope.launch {
            try {
                val bytesToWrite: ByteArray = if (onExportBytes != null) {
                    cachedBytes ?: onExportBytes()
                } else {
                    cachedJson.ifEmpty { onExportJson() }.toByteArray(Charsets.UTF_8)
                }
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(bytesToWrite)
                    } ?: throw IllegalStateException("Unable to open destination file")
                }
                val sizeText = CloudBackupCodec.formatByteSize(bytesToWrite.size)
                exportStatusMessage = "Backup exported successfully ($sizeText)"
                isExportError = false
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                exportStatusMessage = "Export failed: ${e.localizedMessage ?: "Unknown error"}"
                isExportError = true
            } finally {
                pendingExportData = ""
                pendingExportBytes = null
                isExporting = false
            }
        }
    }

    // SAF OpenDocument Launcher for Import (supports binary .gz as well as legacy JSON backups)
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            isImporting = false
            return@rememberLauncherForActivityResult
        }
        coroutineScope.launch {
            try {
                val rawBytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        stream.readBytes()
                    }
                }
                if (rawBytes != null && rawBytes.isNotEmpty()) {
                    val result = if (onImportBytes != null) {
                        onImportBytes(rawBytes)
                    } else {
                        onImportJson(rawBytes.toString(Charsets.UTF_8))
                    }
                    if (result.isSuccess) {
                        val count = result.getOrDefault(0)
                        importStatusMessage = "Restored $count items & settings"
                        isImportError = false
                    } else {
                        importStatusMessage = result.exceptionOrNull()?.message ?: "Invalid backup file format"
                        isImportError = true
                    }
                } else {
                    importStatusMessage = "The selected backup file is empty"
                    isImportError = true
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                importStatusMessage = "Import failed: ${e.localizedMessage ?: "Unknown error"}"
                isImportError = true
            } finally {
                isImporting = false
            }
        }
    }

    // Pure monochrome flat field colors (zero accent tint, zero glow)
    val monochromeInputColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = colors.fieldContainer,
        unfocusedContainerColor = colors.fieldContainer,
        disabledContainerColor = colors.fieldContainer.copy(alpha = 0.6f),
        errorContainerColor = colors.fieldContainer,
        focusedBorderColor = colors.textPrimary.copy(alpha = 0.42f),
        unfocusedBorderColor = Color.Transparent,
        disabledBorderColor = Color.Transparent,
        errorBorderColor = colors.danger.copy(alpha = 0.72f),
        focusedTextColor = colors.textPrimary,
        unfocusedTextColor = colors.textPrimary,
        focusedLabelColor = colors.textSecondary,
        unfocusedLabelColor = colors.textSecondary,
        cursorColor = colors.textPrimary
    )

    val fieldShape = RoundedCornerShape(SettingsTokens.FieldRadius)

    // =========================================================================
    // SHEET 1: SIGN OUT CONFIRMATION
    // =========================================================================
    if (showSignOutConfirmDialog) {
        val accountLabel = supabaseSyncState.username.trim().ifBlank { "your account" }
        SettingsConfirmBottomSheet(
            title = "Log out?",
            subtitle = accountLabel,
            message = "You will be logged out of $accountLabel. Your local library stays on this device, and auto sync will pause until you sign in again.",
            confirmLabel = "Log out",
            cancelLabel = "Cancel",
            isDanger = true,
            onDismissRequest = { showSignOutConfirmDialog = false },
            onConfirm = {
                showSignOutConfirmDialog = false
                onSupabaseSignOut()
            },
            modifier = Modifier.testTag("supabase_signout_sheet"),
            confirmTestTag = "supabase_confirm_signout_button",
            cancelTestTag = "supabase_cancel_signout_button"
        )
    }

    // =========================================================================
    // SHEET 2: PROTECT CLOUD BACKUP (CONFLICT RESOLUTION)
    // =========================================================================
    val conflictPrompt = supabaseSyncState.pendingConflictPrompt
    if (conflictPrompt != null) {
        val cloudDateText = remember(conflictPrompt.remoteUpdatedAtMs) {
            if (conflictPrompt.remoteUpdatedAtMs > 0L) {
                BackupDateFormats.formatShort(conflictPrompt.remoteUpdatedAtMs)
            } else {
                "Existing backup"
            }
        }
        val cloudSizeText = if (conflictPrompt.remoteCompressedBytes > 0) {
            CloudBackupCodec.formatByteSize(conflictPrompt.remoteCompressedBytes)
        } else {
            "-"
        }

        SettingsModalBottomSheet(
            title = "Protect Cloud Backup",
            subtitle = "Overwrite prevented to keep data safe",
            onDismissRequest = onDismissConflictPrompt,
            modifier = Modifier.testTag("supabase_conflict_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                GroupedCard(colors = colors) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = conflictPrompt.reason,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = colors.textSecondary
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(fieldShape)
                                    .background(colors.fieldContainer)
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = "This Device",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textSecondary
                                )
                                Text(
                                    text = "${conflictPrompt.localRealItemsCount} custom items",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "${conflictPrompt.localItemsCount} total incl. samples",
                                    fontSize = 11.sp,
                                    color = colors.textSecondary
                                )
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(fieldShape)
                                    .background(colors.fieldContainer)
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = "Cloud Backup",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textSecondary
                                )
                                Text(
                                    text = "${conflictPrompt.remoteItemsCount} items",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "$cloudDateText • $cloudSizeText",
                                    fontSize = 11.sp,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = onResolveConflictSmartMerge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("supabase_conflict_smart_merge_button"),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primaryButtonBg,
                        contentColor = colors.primaryButtonText
                    )
                ) {
                    Text(
                        text = "Smart Merge & Sync (Recommended)",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Button(
                    onClick = onResolveConflictRestore,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("supabase_conflict_restore_button"),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.buttonContainer,
                        contentColor = colors.textPrimary
                    )
                ) {
                    Text(
                        text = "Restore Cloud Backup First",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                SettingsBottomSheetActionRow(
                    secondaryLabel = "Cancel",
                    onSecondaryClick = onDismissConflictPrompt,
                    primaryLabel = "Overwrite Cloud",
                    onPrimaryClick = onResolveConflictOverwrite,
                    isPrimaryDanger = true,
                    secondaryTestTag = "supabase_conflict_cancel_button",
                    primaryTestTag = "supabase_conflict_overwrite_button"
                )
            }
        }
    }

    // =========================================================================
    // SHEET 3: RESTORE HISTORY (SNAPSHOTS)
    // =========================================================================
    if (showSnapshotsDialog) {
        val snapshots = supabaseSyncState.availableSnapshots
        val isBusySnap = supabaseSyncState.isRestoring || supabaseSyncState.isSyncing

        SettingsModalBottomSheet(
            title = "Restore History",
            subtitle = "${snapshots.size} saved backup snapshots",
            onDismissRequest = { showSnapshotsDialog = false },
            modifier = Modifier.testTag("supabase_snapshots_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onCreateManualSnapshot,
                    enabled = !isBusySnap,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("supabase_create_snapshot_button"),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primaryButtonBg,
                        contentColor = colors.primaryButtonText,
                        disabledContainerColor = colors.buttonContainer,
                        disabledContentColor = colors.textSecondary
                    )
                ) {
                    Text(
                        text = "Save Restore Point Now",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Button(
                    onClick = {
                        sqlCopiedFeedback = false
                        showHistorySqlDialog = true
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("supabase_open_history_sql_button"),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.buttonContainer,
                        contentColor = colors.textPrimary
                    )
                ) {
                    Text(
                        text = "Cloud History SQL Setup (Optional)",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (snapshots.isEmpty()) {
                    GroupedCard(colors = colors) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.HISTORY),
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(26.dp)
                            )
                            Text(
                                text = "No snapshots saved yet",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "Automatic safety snapshots are created before uploads, restores, and smart merges.",
                                fontSize = 12.sp,
                                color = colors.textSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    val snapshotsListState = rememberLazyListState()
                    LazyColumn(
                        state = snapshotsListState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(
                            items = snapshots,
                            key = { it.id },
                            contentType = { "snapshot_item" }
                        ) { snap ->
                            val snapDate = remember(snap.createdAtMs) {
                                BackupDateFormats.formatSnapshot(snap.createdAtMs)
                            }
                            val snapSize = remember(snap.compressedBytes) {
                                CloudBackupCodec.formatByteSize(snap.compressedBytes)
                            }

                            GroupedCard(colors = colors) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .background(colors.buttonContainer)
                                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                                ) {
                                                    Text(
                                                        text = snap.source,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = colors.textPrimary
                                                    )
                                                }
                                                Text(
                                                    text = VaultSnapshotReason.labelFor(snap.reason),
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = colors.textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(
                                                text = snapDate,
                                                fontSize = 11.5.sp,
                                                color = colors.textSecondary
                                            )
                                        }

                                        IconButton(
                                            onClick = { onDeleteSnapshot(snap.id) },
                                            enabled = !isBusySnap,
                                            modifier = Modifier.testTag("supabase_snapshot_delete_${snap.id}")
                                        ) {
                                            Icon(
                                                imageVector = appIcon(AppIconRole.DELETE),
                                                contentDescription = "Delete snapshot",
                                                tint = colors.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = "${snap.itemsCount} items ($snapSize) • ${snap.linksCount} scenes, ${snap.actorsCount} actors, ${snap.studiosCount} studios",
                                        fontSize = 11.5.sp,
                                        color = colors.textSecondary
                                    )

                                    SettingsBottomSheetActionRow(
                                        secondaryLabel = "Exact Restore",
                                        onSecondaryClick = {
                                            showSnapshotsDialog = false
                                            onRestoreSnapshot(snap.id, false)
                                        },
                                        primaryLabel = "Smart Merge",
                                        onPrimaryClick = {
                                            showSnapshotsDialog = false
                                            onRestoreSnapshot(snap.id, true)
                                        },
                                        secondaryEnabled = !isBusySnap,
                                        primaryEnabled = !isBusySnap,
                                        secondaryTestTag = "supabase_snapshot_restore_${snap.id}",
                                        primaryTestTag = "supabase_snapshot_merge_${snap.id}"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // =========================================================================
    // SHEET 4: OPTIONAL CLOUD HISTORY SQL SETUP
    // =========================================================================
    if (showHistorySqlDialog) {
        SettingsModalBottomSheet(
            title = "Supabase Cloud History SQL",
            subtitle = "Optional server-side 15-version archive & trigger",
            onDismissRequest = { showHistorySqlDialog = false },
            modifier = Modifier.testTag("supabase_history_sql_dialog")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Run this idempotent SQL once in your Supabase SQL Editor to enable automatic server-side backup history before every cloud update.",
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = colors.textSecondary
                )

                GroupedCard(colors = colors) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 180.dp, max = 320.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp)
                    ) {
                        Text(
                            text = SupabaseSyncService.OPTIONAL_HISTORY_SQL_SCRIPT,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colors.textPrimary
                        )
                    }
                }

                SettingsBottomSheetActionRow(
                    secondaryLabel = "Close",
                    onSecondaryClick = { showHistorySqlDialog = false },
                    primaryLabel = if (sqlCopiedFeedback) "SQL Copied" else "Copy SQL",
                    onPrimaryClick = {
                        clipboardManager.setText(AnnotatedString(SupabaseSyncService.OPTIONAL_HISTORY_SQL_SCRIPT))
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        sqlCopiedFeedback = true
                    },
                    secondaryTestTag = "supabase_history_sql_close_button",
                    primaryTestTag = "supabase_copy_history_sql_button"
                )
            }
        }
    }

    // =========================================================================
    // SHEET 5: 2-STEP DELETE MY DATA (ACCOUNT & CLOUD DATA DELETION)
    // =========================================================================
    if (showDeleteAccountDialog) {
        val isActionInFlight = supabaseSyncState.isDeletingAccount
        val accountHandle = supabaseSyncState.username.trim().ifBlank { "your account" }

        SettingsModalBottomSheet(
            title = if (deleteDialogStep == 1) "Verify Password" else "Delete My Data?",
            subtitle = if (deleteDialogStep == 1) accountHandle else "Permanent cloud account removal",
            onDismissRequest = {
                if (!isVerifyingDeletePassword && !isActionInFlight) {
                    showDeleteAccountDialog = false
                }
            },
            dismissEnabled = !isVerifyingDeletePassword && !isActionInFlight,
            modifier = Modifier.testTag("supabase_delete_account_sheet")
        ) {
            AnimatedContent(
                targetState = deleteDialogStep,
                transitionSpec = {
                    (AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut)
                        .using(SizeTransform(clip = false) { _, _ -> AppMotion.DefaultIntSizeSpec })
                },
                label = "delete_account_sheet_step"
            ) { step ->
                if (step == 1) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        GroupedCard(colors = colors) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "Enter your password for $accountHandle to continue deleting your account and cloud data.",
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    color = colors.textSecondary
                                )

                                OutlinedTextField(
                                    value = deletePasswordInput,
                                    onValueChange = {
                                        deletePasswordInput = it
                                        if (deletePasswordError != null) deletePasswordError = null
                                    },
                                    placeholder = {
                                        Text("Enter your password", fontSize = 14.sp, color = colors.textSecondary)
                                    },
                                    singleLine = true,
                                    isError = deletePasswordError != null,
                                    visualTransformation = if (showDeletePassword) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = appIcon(AppIconRole.KEY),
                                            contentDescription = null,
                                            tint = if (deletePasswordError != null) colors.danger else colors.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    trailingIcon = {
                                        IconButton(
                                            onClick = { showDeletePassword = !showDeletePassword },
                                            modifier = Modifier.testTag("supabase_delete_toggle_password")
                                        ) {
                                            Icon(
                                                imageVector = appIcon(
                                                    if (showDeletePassword) AppIconRole.VISIBILITY_OFF else AppIconRole.VISIBILITY
                                                ),
                                                contentDescription = if (showDeletePassword) "Hide password" else "Show password",
                                                tint = colors.textSecondary
                                            )
                                        }
                                    },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Password,
                                        imeAction = ImeAction.Done
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            focusManager.clearFocus()
                                            if (deletePasswordInput.isNotBlank() && !isVerifyingDeletePassword) {
                                                isVerifyingDeletePassword = true
                                                deletePasswordError = null
                                                coroutineScope.launch {
                                                    try {
                                                        val result = onVerifySupabasePassword(deletePasswordInput)
                                                        if (result.isSuccess) {
                                                            deleteCountdownSeconds = 5
                                                            deleteDialogStep = 2
                                                        } else {
                                                            deletePasswordError = result.exceptionOrNull()?.message
                                                                ?: "Incorrect account password."
                                                        }
                                                    } catch (ce: CancellationException) {
                                                        throw ce
                                                    } catch (e: Exception) {
                                                        deletePasswordError = e.localizedMessage
                                                            ?: "Incorrect account password."
                                                    } finally {
                                                        isVerifyingDeletePassword = false
                                                    }
                                                }
                                            }
                                        }
                                    ),
                                    colors = monochromeInputColors,
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("supabase_delete_password_input")
                                )

                                SettingsExpandableVisibility(visible = !deletePasswordError.isNullOrBlank()) {
                                    Text(
                                        text = deletePasswordError.orEmpty(),
                                        fontSize = 12.sp,
                                        color = colors.danger,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }

                        SettingsBottomSheetActionRow(
                            secondaryLabel = "Cancel",
                            onSecondaryClick = {
                                if (!isVerifyingDeletePassword) {
                                    showDeleteAccountDialog = false
                                    deletePasswordInput = ""
                                    deletePasswordError = null
                                }
                            },
                            primaryLabel = if (isVerifyingDeletePassword) "Verifying..." else "Verify",
                            onPrimaryClick = {
                                focusManager.clearFocus()
                                if (deletePasswordInput.isNotBlank() && !isVerifyingDeletePassword) {
                                    isVerifyingDeletePassword = true
                                    deletePasswordError = null
                                    coroutineScope.launch {
                                        try {
                                            val result = onVerifySupabasePassword(deletePasswordInput)
                                            if (result.isSuccess) {
                                                deleteCountdownSeconds = 5
                                                deleteDialogStep = 2
                                            } else {
                                                deletePasswordError = result.exceptionOrNull()?.message
                                                    ?: "Incorrect account password."
                                            }
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (e: Exception) {
                                            deletePasswordError = e.localizedMessage
                                                ?: "Incorrect account password."
                                        } finally {
                                            isVerifyingDeletePassword = false
                                        }
                                    }
                                }
                            },
                            secondaryEnabled = !isVerifyingDeletePassword,
                            primaryEnabled = deletePasswordInput.isNotBlank() && !isVerifyingDeletePassword,
                            isPrimaryDanger = true,
                            isPrimaryLoading = isVerifyingDeletePassword,
                            secondaryTestTag = "supabase_delete_cancel_button",
                            primaryTestTag = "supabase_delete_verify_button"
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        GroupedCard(colors = colors) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.WARNING),
                                        contentDescription = null,
                                        tint = colors.danger,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = "Your account, username, and all cloud backups will be permanently erased and cannot be undone. Your local device library will remain safe.",
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.sp,
                                        color = colors.textPrimary
                                    )
                                }

                                Text(
                                    text = if (deleteCountdownSeconds > 0) {
                                        "Please wait ${deleteCountdownSeconds}s before confirming deletion..."
                                    } else {
                                        "Verification complete. You may now delete your data."
                                    },
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (deleteCountdownSeconds > 0) colors.textSecondary else colors.danger,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        SettingsBottomSheetActionRow(
                            secondaryLabel = "Cancel",
                            onSecondaryClick = {
                                if (!isActionInFlight) {
                                    showDeleteAccountDialog = false
                                    deletePasswordInput = ""
                                    deletePasswordError = null
                                }
                            },
                            primaryLabel = if (deleteCountdownSeconds > 0) {
                                "Delete (${deleteCountdownSeconds}s)"
                            } else {
                                "Delete My Data"
                            },
                            onPrimaryClick = {
                                val verifiedPwd = deletePasswordInput
                                showDeleteAccountDialog = false
                                deletePasswordInput = ""
                                onDeleteSupabaseAccount(verifiedPwd)
                            },
                            secondaryEnabled = !isActionInFlight,
                            primaryEnabled = deleteCountdownSeconds == 0 && !isActionInFlight,
                            isPrimaryDanger = true,
                            secondaryTestTag = "supabase_delete_cancel_button",
                            primaryTestTag = "supabase_delete_confirm_button"
                        )
                    }
                }
            }
        }
    }

    // =========================================================================
    // BOTTOM SHEET: PROFILE & BACKGROUND EDITOR
    // =========================================================================
    if (showProfileEditorSheet) {
        AccountProfileEditorBottomSheet(
            username = supabaseSyncState.username.trim().ifBlank { "Account" },
            initialAvatarUrl = supabaseSyncState.avatarUrl,
            initialAvatarPosX = supabaseSyncState.avatarPosX,
            initialAvatarPosY = supabaseSyncState.avatarPosY,
            initialAvatarZoom = supabaseSyncState.avatarZoom,
            initialBackgroundUrl = supabaseSyncState.backgroundUrl,
            initialBackgroundPosX = supabaseSyncState.backgroundPosX,
            initialBackgroundPosY = supabaseSyncState.backgroundPosY,
            initialBackgroundZoom = supabaseSyncState.backgroundZoom,
            isSaving = supabaseSyncState.isUpdatingAvatar,
            onDismiss = { showProfileEditorSheet = false },
            onSaveProfileMedia = { avatarUrl, ax, ay, az, bgUrl, bx, by, bz ->
                onUpdateSupabaseProfileMedia(avatarUrl, ax, ay, az, bgUrl, bx, by, bz)
            },
            colors = colors
        )
    }

    // =========================================================================
    // MAIN ACCOUNT & LOCAL BACKUP CONTENT
    // =========================================================================
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(SettingsTokens.GroupSpacing)
    ) {
        // ---------------------------------------------------------------------
        // SECTION 1: ACCOUNT & CLOUD VAULT
        // ---------------------------------------------------------------------
        if (supabaseSyncState.isAuthenticated) {
            val isBusy = supabaseSyncState.isSyncing ||
                supabaseSyncState.isRestoring ||
                supabaseSyncState.isDeletingAccount
            val displayUsername = supabaseSyncState.username.trim().ifBlank { "Account" }
            val avatarInitial = displayUsername.take(1).uppercase().ifBlank { "?" }
            val cleanAvatarUrl = supabaseSyncState.avatarUrl.trim()
            val cloudBytes = supabaseSyncState.uploadedCompressedBytes
            val cloudSizeLabel = if (cloudBytes > 0) {
                CloudBackupCodec.formatByteSize(cloudBytes)
            } else {
                "0 B"
            }
            val cloudSubtitleLabel = if (supabaseSyncState.cloudItemsCount > 0) {
                "${supabaseSyncState.cloudItemsCount} items"
            } else {
                "No backup yet"
            }
            val lastSyncLabel = remember(supabaseSyncState.lastSyncAt) {
                if (supabaseSyncState.lastSyncAt > 0L) {
                    BackupDateFormats.formatShort(supabaseSyncState.lastSyncAt)
                } else {
                    "Never"
                }
            }
            val lastSyncSubtitleLabel = if (supabaseSyncState.autoSyncEnabled) {
                "Auto sync on"
            } else {
                "Manual sync"
            }

            // 1A. Fixed Profile Card (Background + Soft Gradient Mask + Left Avatar + Right Username)
            Column {
                SettingsSectionHeader(text = "Account")

                AccountProfileBannerCard(
                    username = displayUsername,
                    avatarUrl = cleanAvatarUrl,
                    avatarPosX = supabaseSyncState.avatarPosX,
                    avatarPosY = supabaseSyncState.avatarPosY,
                    avatarZoom = supabaseSyncState.avatarZoom,
                    backgroundUrl = supabaseSyncState.backgroundUrl,
                    backgroundPosX = supabaseSyncState.backgroundPosX,
                    backgroundPosY = supabaseSyncState.backgroundPosY,
                    backgroundZoom = supabaseSyncState.backgroundZoom,
                    showEditButton = true,
                    isUpdating = supabaseSyncState.isUpdatingAvatar,
                    enabled = !isBusy,
                    onEditClick = { showProfileEditorSheet = true },
                    colors = colors
                )
            }

            // 1B. Side-by-Side Cloud Data & Last Sync Cards (each with title above its rounded card)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    SettingsSectionHeader(text = "Cloud Data")
                    GroupedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("supabase_cloud_size_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = cloudSizeLabel,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = cloudSubtitleLabel,
                                fontSize = 12.5.sp,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    SettingsSectionHeader(text = "Last Sync")
                    GroupedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = lastSyncLabel,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = lastSyncSubtitleLabel,
                                fontSize = 12.5.sp,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 1C. Unified Sync & Account Actions Card
            GroupedCard {
                SettingsRow(
                    title = "Auto Sync",
                    subtitle = if (supabaseSyncState.isSyncing && supabaseSyncState.autoSyncEnabled) {
                        "Syncing in the background..."
                    } else {
                        "Sync changes automatically"
                    },
                    iconRole = AppIconRole.REFRESH,
                    trailing = {
                        AppSwitch(
                            checked = supabaseSyncState.autoSyncEnabled,
                            onCheckedChange = onToggleSupabaseAutoSync,
                            modifier = Modifier.testTag("supabase_auto_sync_switch")
                        )
                    },
                    onClick = { onToggleSupabaseAutoSync(!supabaseSyncState.autoSyncEnabled) }
                )

                SettingsExpandableVisibility(
                    visible = supabaseSyncState.isError && !supabaseSyncState.statusMessage.isNullOrBlank(),
                    label = "signed_in_status_banner"
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsDivider()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.ERROR),
                                contentDescription = null,
                                tint = colors.danger,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = supabaseSyncState.statusMessage.orEmpty(),
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                                color = colors.danger
                            )
                        }
                    }
                }

                SettingsDivider()

                SettingsRow(
                    title = if (supabaseSyncState.isDeletingAccount) {
                        "Deleting My Data..."
                    } else {
                        "Delete My Data"
                    },
                    subtitle = "Permanently remove account & cloud data",
                    iconRole = AppIconRole.DELETE,
                    danger = true,
                    onClick = if (!isBusy) {
                        {
                            deleteDialogStep = 1
                            deletePasswordInput = ""
                            showDeletePassword = false
                            isVerifyingDeletePassword = false
                            deletePasswordError = null
                            deleteCountdownSeconds = 5
                            showDeleteAccountDialog = true
                        }
                    } else null,
                    modifier = Modifier.testTag("supabase_delete_account_button")
                )

                SettingsDivider()

                SettingsRow(
                    title = "Log out",
                    iconRole = AppIconRole.EXTERNAL_PLAYER,
                    danger = true,
                    onClick = if (!isBusy) {
                        { showSignOutConfirmDialog = true }
                    } else null,
                    modifier = Modifier.testTag("supabase_signout_button")
                )
            }
        } else {
            // =================================================================
            // FLAT MONOCHROME SIGN IN / SIGN UP CARD (DEFAULTS TO SIGN IN)
            // =================================================================
            val cleanSignUpUsername = SupabaseSyncService.sanitizeUsername(signupUsernameInput)
            val isSignUpUsernameValid = cleanSignUpUsername != null && isUsernameAvailable != false
            val canSubmitAuth = if (isSignUpMode) {
                !supabaseSyncState.isLoadingAuth &&
                    isSignUpUsernameValid &&
                    !isCheckingUsernameAvailability &&
                    emailInput.isNotBlank() &&
                    passwordInput.isNotBlank()
            } else {
                !supabaseSyncState.isLoadingAuth &&
                    identifierInput.isNotBlank() &&
                    passwordInput.isNotBlank()
            }
            val isConfirmCardVisible = supabaseSyncState.awaitingEmailConfirmation

            Column {
                SettingsSectionHeader(text = "Account")

                GroupedCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp)
                    ) {
                        // Clean Monochrome Header Copy
                        AnimatedContent(
                            targetState = isSignUpMode,
                            transitionSpec = {
                                AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut
                            },
                            label = "auth_header_copy"
                        ) { signUp ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = if (signUp) "Create Account" else "Sign In",
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = if (signUp) {
                                        "Choose a unique username to back up your library."
                                    } else {
                                        "Sign in with your username or email."
                                    },
                                    fontSize = 13.sp,
                                    color = colors.textSecondary
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Expandable Sign Up Username Field (spacing inside wrapper so collapse reaches exact 0dp smoothly)
                        SettingsExpandableVisibility(
                            visible = isSignUpMode,
                            label = "signup_username_field"
                        ) {
                            val trimmedU = signupUsernameInput.trim()
                            val hasFormatIssue = trimmedU.isNotEmpty() && cleanSignUpUsername == null
                            val isTaken = isUsernameAvailable == false
                            Column(modifier = Modifier.fillMaxWidth()) {
                                AccountCapsuleTextField(
                                    value = signupUsernameInput,
                                    onValueChange = { signupUsernameInput = it.replace(" ", "") },
                                    placeholder = "Username",
                                    colors = colors,
                                    isError = hasFormatIssue || isTaken,
                                    leadingIcon = {
                                        Icon(
                                            imageVector = appIcon(AppIconRole.ACTOR),
                                            contentDescription = null,
                                            tint = if (hasFormatIssue || isTaken) colors.danger else colors.textSecondary,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    },
                                    trailingIcon = if (isCheckingUsernameAvailability || isUsernameAvailable == true || isTaken || hasFormatIssue) {
                                        {
                                            when {
                                                isCheckingUsernameAvailability -> {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
                                                        strokeWidth = 2.dp,
                                                        color = colors.textSecondary
                                                    )
                                                }
                                                isUsernameAvailable == true -> {
                                                    Icon(
                                                        imageVector = appIcon(AppIconRole.CHECK_CIRCLE),
                                                        contentDescription = "Username available",
                                                        tint = colors.textPrimary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                                isTaken || hasFormatIssue -> {
                                                    Icon(
                                                        imageVector = appIcon(AppIconRole.ERROR),
                                                        contentDescription = "Username unavailable",
                                                        tint = colors.danger,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    } else null,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Ascii,
                                        imeAction = ImeAction.Next
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("supabase_username_input")
                                )

                                if (trimmedU.isNotEmpty()) {
                                    val hintText = when {
                                        hasFormatIssue -> "3-24 chars: letters, numbers, '.', '_', '-' (no @)"
                                        isCheckingUsernameAvailability -> "Checking availability..."
                                        isUsernameAvailable == true -> "Username is available"
                                        isTaken -> "Username is already taken"
                                        else -> null
                                    }
                                    if (hintText != null) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = hintText,
                                            fontSize = 12.sp,
                                            color = when {
                                                hasFormatIssue || isTaken -> colors.danger
                                                isUsernameAvailable == true -> colors.textPrimary
                                                else -> colors.textSecondary
                                            },
                                            modifier = Modifier.padding(horizontal = 4.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(12.dp))
                            }
                        }

                        // Email (Sign Up) / Username or Email (Sign In)
                        if (isSignUpMode) {
                            AccountCapsuleTextField(
                                value = emailInput,
                                onValueChange = { emailInput = it },
                                placeholder = "Email address",
                                colors = colors,
                                leadingIcon = {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.URL_LINK),
                                        contentDescription = null,
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Email,
                                    imeAction = ImeAction.Next
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("supabase_email_input")
                            )
                        } else {
                            AccountCapsuleTextField(
                                value = identifierInput,
                                onValueChange = { identifierInput = it },
                                placeholder = "Username or email",
                                colors = colors,
                                leadingIcon = {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.ACTOR),
                                        contentDescription = null,
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Email,
                                    imeAction = ImeAction.Next
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .autofill(
                                        autofillTypes = listOf(
                                            AutofillType.Username,
                                            AutofillType.EmailAddress
                                        ),
                                        value = identifierInput,
                                        onFill = { identifierInput = it }
                                    )
                                    .testTag("supabase_email_input")
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Password Field
                        key(isSignUpMode) {
                            AccountCapsuleTextField(
                                value = passwordInput,
                                onValueChange = { passwordInput = it },
                                placeholder = if (isSignUpMode) "Password (at least 6 characters)" else "Password",
                                colors = colors,
                                leadingIcon = {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.KEY),
                                        contentDescription = null,
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                },
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        focusManager.clearFocus()
                                        if (canSubmitAuth) {
                                            if (isSignUpMode) {
                                                pendingAutofillCommit = false
                                                onSupabaseSignUp(signupUsernameInput, emailInput, passwordInput)
                                            } else {
                                                pendingAutofillCommit = true
                                                onSupabaseSignIn(identifierInput, passwordInput)
                                            }
                                        }
                                    }
                                ),
                                trailingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                role = Role.Button,
                                                onClick = { showPassword = !showPassword }
                                            )
                                            .testTag("supabase_toggle_password_visibility"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = appIcon(
                                                if (showPassword) AppIconRole.VISIBILITY_OFF else AppIconRole.VISIBILITY
                                            ),
                                            contentDescription = if (showPassword) "Hide password" else "Show password",
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .let { baseModifier ->
                                        if (!isSignUpMode) {
                                            baseModifier.autofill(
                                                autofillTypes = listOf(AutofillType.Password),
                                                value = passwordInput,
                                                onFill = { passwordInput = it }
                                            )
                                        } else {
                                            baseModifier
                                        }
                                    }
                                    .testTag("supabase_password_input")
                            )
                        }

                        // Expandable Sign Up Password Length Hint
                        SettingsExpandableVisibility(
                            visible = isSignUpMode,
                            label = "signup_password_hint"
                        ) {
                            val meetsMinLen = passwordInput.length >= 6
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.CHECK_CIRCLE),
                                        contentDescription = null,
                                        tint = if (meetsMinLen) colors.textPrimary else colors.textSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Minimum 6 characters",
                                        fontSize = 12.sp,
                                        color = if (meetsMinLen) colors.textPrimary else colors.textSecondary
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Primary Monochrome Pill Submit Button
                        Button(
                            onClick = {
                                focusManager.clearFocus()
                                if (isSignUpMode) {
                                    pendingAutofillCommit = false
                                    onSupabaseSignUp(signupUsernameInput, emailInput, passwordInput)
                                } else {
                                    pendingAutofillCommit = true
                                    onSupabaseSignIn(identifierInput, passwordInput)
                                }
                            },
                            enabled = canSubmitAuth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("supabase_auth_submit_button"),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primaryButtonBg,
                                contentColor = colors.primaryButtonText,
                                disabledContainerColor = colors.buttonContainer,
                                disabledContentColor = colors.textSecondary
                            )
                        ) {
                            if (supabaseSyncState.isLoadingAuth) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(17.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.primaryButtonText
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = if (isSignUpMode) "Creating Account..." else "Signing In...",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.5.sp
                                )
                            } else {
                                AnimatedContent(
                                    targetState = isSignUpMode,
                                    transitionSpec = {
                                        AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut
                                    },
                                    label = "auth_submit_label"
                                ) { signUp ->
                                    Text(
                                        text = if (signUp) "Create Account" else "Sign In",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.5.sp
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Classic English Sign In / Sign Up Mode Toggle
                        AnimatedContent(
                            targetState = isSignUpMode,
                            transitionSpec = {
                                AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut
                            },
                            label = "auth_mode_toggle_prompt"
                        ) { signUp ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (signUp) "Already have an account?" else "Don't have an account?",
                                    fontSize = 13.sp,
                                    color = colors.textSecondary
                                )
                                TextButton(
                                    onClick = {
                                        focusManager.clearFocus()
                                        isSignUpMode = !signUp
                                        onClearSupabaseStatus()
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag(if (signUp) "supabase_tab_signin" else "supabase_tab_signup")
                                ) {
                                    Text(
                                        text = if (signUp) "Sign in" else "Sign up",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary
                                    )
                                }
                            }
                        }

                        // Automatic Email Confirmation & 6-Digit OTP Card (shown only when awaiting confirmation)
                        SettingsExpandableVisibility(
                            visible = isConfirmCardVisible,
                            label = "email_confirmation_box"
                        ) {
                            val targetEmail = if (isSignUpMode) {
                                emailInput.trim().ifBlank { supabaseSyncState.pendingConfirmationEmail }
                            } else {
                                val idTrimmed = identifierInput.trim()
                                if (idTrimmed.contains("@")) {
                                    idTrimmed
                                } else {
                                    supabaseSyncState.pendingConfirmationEmail.ifBlank { emailInput.trim() }
                                }
                            }
                            val canConfirmSignIn = !supabaseSyncState.isLoadingAuth &&
                                targetEmail.isNotBlank() &&
                                (passwordInput.isNotBlank() || supabaseSyncState.hasPendingConfirmationPassword)

                            Column(modifier = Modifier.fillMaxWidth()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(colors.fieldContainer)
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Email Confirmation",
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.textPrimary
                                        )
                                        IconButton(
                                            onClick = { onSupabaseDismissConfirmation() },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                                                contentDescription = "Dismiss confirmation card",
                                                tint = colors.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = if (targetEmail.isNotBlank()) {
                                            "Confirm your email ($targetEmail) via the link sent to your inbox, then tap below — or enter the 6-digit code."
                                        } else {
                                            "Enter your email above, click the confirmation link in your inbox, or enter your 6-digit code below."
                                        },
                                        fontSize = 12.5.sp,
                                        lineHeight = 17.sp,
                                        color = colors.textSecondary
                                    )

                                    if (passwordInput.isBlank() && !supabaseSyncState.hasPendingConfirmationPassword) {
                                        Text(
                                            text = "Enter your password above to use 'I Confirmed My Email'.",
                                            fontSize = 12.sp,
                                            color = colors.textPrimary
                                        )
                                    }

                                    Button(
                                        onClick = {
                                            focusManager.clearFocus()
                                            if (!isSignUpMode) {
                                                pendingAutofillCommit = true
                                            }
                                            onSupabaseSignIn(targetEmail, passwordInput)
                                        },
                                        enabled = canConfirmSignIn,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(46.dp)
                                            .testTag("supabase_confirmed_signin_button"),
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.primaryButtonBg,
                                            contentColor = colors.primaryButtonText,
                                            disabledContainerColor = colors.buttonContainer,
                                            disabledContentColor = colors.textSecondary
                                        )
                                    ) {
                                        Text(
                                            text = "I Confirmed My Email",
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.5.sp
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        AccountCapsuleTextField(
                                            value = otpCodeInput,
                                            onValueChange = { otpCodeInput = it.filter { ch -> ch.isDigit() }.take(8) },
                                            placeholder = "6-digit code",
                                            colors = colors,
                                            containerColor = colors.cardContainer,
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Number,
                                                imeAction = ImeAction.Done
                                            ),
                                            keyboardActions = KeyboardActions(
                                                onDone = {
                                                    focusManager.clearFocus()
                                                    if (!supabaseSyncState.isLoadingAuth &&
                                                        targetEmail.isNotBlank() &&
                                                        otpCodeInput.length >= 6
                                                    ) {
                                                        onSupabaseVerifyOtp(targetEmail, otpCodeInput)
                                                    }
                                                }
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("supabase_otp_input")
                                        )
                                        Button(
                                            onClick = {
                                                focusManager.clearFocus()
                                                onSupabaseVerifyOtp(targetEmail, otpCodeInput)
                                            },
                                            enabled = !supabaseSyncState.isLoadingAuth &&
                                                targetEmail.isNotBlank() &&
                                                otpCodeInput.length >= 6,
                                            modifier = Modifier
                                                .height(50.dp)
                                                .testTag("supabase_verify_otp_button"),
                                            shape = CircleShape,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = colors.primaryButtonBg,
                                                contentColor = colors.primaryButtonText,
                                                disabledContainerColor = colors.buttonContainer,
                                                disabledContentColor = colors.textSecondary
                                            )
                                        ) {
                                            Text(
                                                text = "Verify",
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }

                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        TextButton(
                                            onClick = { onSupabaseResendConfirmation(targetEmail) },
                                            enabled = !supabaseSyncState.isLoadingAuth && targetEmail.isNotBlank(),
                                            modifier = Modifier.testTag("supabase_resend_confirmation_button")
                                        ) {
                                            Text(
                                                text = "Resend confirmation email",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = colors.textPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Status Message Banner (Monochrome info, danger only on error)
                        val showStatusMsg = !supabaseSyncState.statusMessage.isNullOrBlank() &&
                            (!isConfirmCardVisible || supabaseSyncState.isError || supabaseSyncState.statusMessage.orEmpty().contains("resent", ignoreCase = true))

                        SettingsExpandableVisibility(
                            visible = showStatusMsg,
                            label = "auth_status_banner"
                        ) {
                            val isErr = supabaseSyncState.isError
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(fieldShape)
                                        .background(colors.fieldContainer)
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = appIcon(
                                            if (isErr) AppIconRole.ERROR else AppIconRole.CHECK_CIRCLE
                                        ),
                                        contentDescription = null,
                                        tint = if (isErr) colors.danger else colors.textPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = supabaseSyncState.statusMessage.orEmpty(),
                                        fontSize = 12.5.sp,
                                        lineHeight = 17.sp,
                                        color = if (isErr) colors.danger else colors.textPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---------------------------------------------------------------------
        // SECTION 2: LOCAL BACKUP (JSON EXPORT / IMPORT ONLY)
        // ---------------------------------------------------------------------
        Column {
            SettingsSectionHeader(text = "Local Backup")

            GroupedCard {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsRow(
                        title = "Export Backup File",
                        subtitle = "Save a compressed backup file to your device",
                        iconRole = AppIconRole.FILE_DOWNLOAD,
                        trailing = {
                            if (isExporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.textPrimary
                                )
                            } else {
                                SettingsNavigationChevron()
                            }
                        },
                        onClick = if (!isExporting && !isImporting) {
                            {
                                isExporting = true
                                coroutineScope.launch {
                                    try {
                                        val timestamp = BackupDateFormats.formatFileTimestamp()
                                        if (onExportBytes != null) {
                                            pendingExportBytes = onExportBytes()
                                            onBeforeExternalActivityLaunch()
                                            exportLauncher.launch("goony_backup_$timestamp.json.gz")
                                        } else {
                                            val json = onExportJson()
                                            pendingExportData = json
                                            onBeforeExternalActivityLaunch()
                                            exportLauncher.launch("goony_backup_$timestamp.json")
                                        }
                                    } catch (e: Exception) {
                                        isExporting = false
                                        exportStatusMessage = "Export failed: ${e.localizedMessage ?: "Unknown error"}"
                                        isExportError = true
                                    }
                                }
                            }
                        } else null,
                        modifier = Modifier.testTag("local_export_button")
                    )

                    SettingsExpandableVisibility(
                        visible = !exportStatusMessage.isNullOrBlank(),
                        label = "local_export_status"
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(
                                start = SettingsTokens.RowHorizontalPadding,
                                end = SettingsTokens.RowHorizontalPadding,
                                bottom = 14.dp
                            )
                        ) {
                            Icon(
                                imageVector = appIcon(
                                    if (isExportError) AppIconRole.ERROR else AppIconRole.CHECK_CIRCLE
                                ),
                                contentDescription = null,
                                tint = if (isExportError) colors.danger else colors.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = exportStatusMessage.orEmpty(),
                                fontSize = 12.5.sp,
                                color = if (isExportError) colors.danger else colors.textSecondary
                            )
                        }
                    }
                }

                SettingsDivider()

                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsRow(
                        title = "Import Backup File",
                        subtitle = "Restore scenes, actors and settings from file",
                        iconRole = AppIconRole.FILE_UPLOAD,
                        trailing = {
                            if (isImporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.textPrimary
                                )
                            } else {
                                SettingsNavigationChevron()
                            }
                        },
                        onClick = if (!isExporting && !isImporting) {
                            {
                                isImporting = true
                                onBeforeExternalActivityLaunch()
                                importLauncher.launch(arrayOf("application/gzip", "application/x-gzip", "application/json", "text/*", "*/*"))
                            }
                        } else null,
                        modifier = Modifier.testTag("local_import_button")
                    )

                    SettingsExpandableVisibility(
                        visible = !importStatusMessage.isNullOrBlank(),
                        label = "local_import_status"
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(
                                start = SettingsTokens.RowHorizontalPadding,
                                end = SettingsTokens.RowHorizontalPadding,
                                bottom = 14.dp
                            )
                        ) {
                            Icon(
                                imageVector = appIcon(
                                    if (isImportError) AppIconRole.ERROR else AppIconRole.CHECK_CIRCLE
                                ),
                                contentDescription = null,
                                tint = if (isImportError) colors.danger else colors.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = importStatusMessage.orEmpty(),
                                fontSize = 12.5.sp,
                                color = if (isImportError) colors.danger else colors.textSecondary
                            )
                        }
                    }
                }
            }

            SettingsFooterCaption(
                text = "Export your library and settings into a compact backup file (legacy .json files are also supported on import)."
            )
        }
    }
}

/**
 * 50.dp circular capsule input field matching the 50.dp Sign In pill button:
 * - Optically balanced horizontal insets (18.dp leading icon margin from left curve,
 *   12.dp icon-to-text gap, 8.dp trailing action margin so 36.dp trailing slots sit centered in the right cap)
 * - Exact vertical centerline alignment for icons, single-line text, and placeholders
 */
@Composable
private fun AccountCapsuleTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    colors: SettingsColors,
    modifier: Modifier = Modifier,
    containerColor: Color = colors.fieldContainer,
    isError: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    SettingsCapsuleTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        colors = colors,
        modifier = modifier,
        containerColor = containerColor,
        isError = isError,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions
    )
}


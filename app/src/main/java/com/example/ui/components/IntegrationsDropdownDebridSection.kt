package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.network.NetworkClient
import com.example.network.await
import com.example.network.debrid.RealDebridProvider
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

enum class DebridServiceOption(
    val id: String,
    val title: String,
    val tokenUrlHint: String
) {
    REAL_DEBRID(
        id = "real_debrid",
        title = "Real-Debrid",
        tokenUrlHint = "Get your API token from real-debrid.com/apitoken"
    ),
    TORBOX(
        id = "torbox",
        title = "Torbox",
        tokenUrlHint = "Get your API key from torbox.app/settings"
    )
}

/**
 * Integrations Debrid Section unified with the flat matte Settings design language:
 * - No colored icon discs, no heavy borders, no elevation shadows
 * - Inline value + up/down chevron rows matching the Appearance reference
 * - Flat monochrome fields, verify pill button, and radio-check dropdown menus
 */
@Composable
fun IntegrationsDropdownDebridSection(
    realDebridKey: String,
    onRealDebridKeyChange: (String) -> Unit,
    torboxKey: String,
    onTorboxKeyChange: (String) -> Unit,
    debridOrder: String = "AUTO",
    onDebridOrderChange: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()

    var selectedService by remember {
        mutableStateOf(
            if (realDebridKey.isNotBlank()) DebridServiceOption.REAL_DEBRID
            else if (torboxKey.isNotBlank()) DebridServiceOption.TORBOX
            else DebridServiceOption.REAL_DEBRID
        )
    }

    var isServicesDropdownExpanded by remember { mutableStateOf(false) }
    var isOrderDropdownExpanded by remember { mutableStateOf(false) }
    var showApiKey by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    var verifyJob by remember { mutableStateOf<Job?>(null) }
    var isVerifyingKey by remember(selectedService) { mutableStateOf(false) }
    var keyVerifyStatus by remember(selectedService, realDebridKey, torboxKey) {
        mutableStateOf<Pair<Boolean, String>?>(null)
    }

    DisposableEffect(Unit) {
        onDispose {
            verifyJob?.cancel()
            verifyJob = null
        }
    }

    val activeKey = when (selectedService) {
        DebridServiceOption.REAL_DEBRID -> realDebridKey
        DebridServiceOption.TORBOX -> torboxKey
    }

    val onActiveKeyChange: (String) -> Unit = { newKey ->
        verifyJob?.cancel()
        verifyJob = null
        isVerifyingKey = false
        when (selectedService) {
            DebridServiceOption.REAL_DEBRID -> onRealDebridKeyChange(newKey)
            DebridServiceOption.TORBOX -> onTorboxKeyChange(newKey)
        }
    }

    val priorityShortLabel = when (debridOrder) {
        "REAL_DEBRID_FIRST" -> "Real-Debrid"
        "TORBOX_FIRST" -> "Torbox"
        else -> "Auto"
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionHeader(text = "Debrid")

        GroupedCard {
            // Row 1: Debrid Provider selector
            Box(modifier = Modifier.fillMaxWidth()) {
                SettingsRow(
                    title = "Debrid Service",
                    trailing = {
                        SettingsValueChevron(
                            value = selectedService.title,
                            colors = settingsColors
                        )
                    },
                    onClick = { isServicesDropdownExpanded = true }
                )

                UnifiedAnimatedDropdownMenu(
                    expanded = isServicesDropdownExpanded,
                    onDismissRequest = { isServicesDropdownExpanded = false },
                    containerColor = settingsColors.cardContainer,
                    shape = RoundedCornerShape(18.dp)
                ) {
                    DebridServiceOption.entries.forEach { option ->
                        val isCurrentSelected = selectedService == option
                        DropdownMenuItem(
                            text = {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 12.dp)
                                    ) {
                                        Text(
                                            text = option.title,
                                            fontSize = 15.sp,
                                            color = settingsColors.textPrimary,
                                            fontWeight = if (isCurrentSelected) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                        Text(
                                            text = if (option == DebridServiceOption.REAL_DEBRID) {
                                                "Multi-hoster & cloud caching"
                                            } else {
                                                "Torrent cloud & direct downloads"
                                            },
                                            fontSize = 12.sp,
                                            color = settingsColors.textSecondary,
                                            maxLines = 1
                                        )
                                    }
                                    SettingsRadioIndicator(
                                        selected = isCurrentSelected,
                                        colors = settingsColors
                                    )
                                }
                            },
                            onClick = {
                                verifyJob?.cancel()
                                verifyJob = null
                                isVerifyingKey = false
                                selectedService = option
                                isServicesDropdownExpanded = false
                            },
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            SettingsDivider()

            // Row 2: API Key Field + Verify Pill
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SettingsTokens.RowHorizontalPadding, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "${selectedService.title} API Key",
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = settingsColors.textPrimary
                )

                SettingsCapsuleTextField(
                    value = activeKey,
                    onValueChange = onActiveKeyChange,
                    placeholder = "Paste ${selectedService.title} API token...",
                    colors = settingsColors,
                    leadingIcon = {
                        Icon(
                            imageVector = appIcon(AppIconRole.KEY),
                            contentDescription = null,
                            tint = settingsColors.textSecondary,
                            modifier = Modifier.size(19.dp)
                        )
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { showApiKey = !showApiKey },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(
                                    if (showApiKey) AppIconRole.VISIBILITY_OFF else AppIconRole.VISIBILITY
                                ),
                                contentDescription = if (showApiKey) "Hide API Key" else "Show API Key",
                                tint = settingsColors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("debrid_api_key_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(settingsColors.buttonContainer)
                            .clickable(enabled = !isVerifyingKey) {
                                val requestService = selectedService
                                val cleanKey = RealDebridProvider.sanitizeApiKey(activeKey)
                                if (cleanKey.isEmpty()) {
                                    keyVerifyStatus = false to "Enter an API key first."
                                    return@clickable
                                }
                                verifyJob?.cancel()
                                isVerifyingKey = true
                                keyVerifyStatus = null
                                verifyJob = coroutineScope.launch {
                                    val result: Pair<Boolean, String> = if (requestService == DebridServiceOption.REAL_DEBRID) {
                                        val st = RealDebridProvider.inspectAccountStatus(cleanKey)
                                        when {
                                            !st.isReachable -> false to "Connection error: ${st.errorMessage}"
                                            !st.isAuthorized -> false to "Invalid token (${st.errorMessage})"
                                            st.isPremium -> {
                                                val userPart = st.username.takeIf { it.isNotBlank() }?.let { "$it • " }.orEmpty()
                                                true to "Premium active (${userPart}${st.premiumDaysLeft}d left)"
                                            }
                                            else -> {
                                                val userPart = st.username.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                                                false to "Premium expired$userPart"
                                            }
                                        }
                                    } else {
                                        withContext(Dispatchers.IO) {
                                            runCatching {
                                                val req = Request.Builder()
                                                    .url("https://api.torbox.app/v1/api/user/me")
                                                    .header("Authorization", "Bearer $cleanKey")
                                                    .build()
                                                val resp = NetworkClient.apiClient.newCall(req).await()
                                                resp.use {
                                                    val body = it.body?.string().orEmpty()
                                                    val code = it.code
                                                    val json = runCatching { JSONObject(body) }.getOrNull()
                                                    val ok = code in 200..299 && json?.optBoolean("success", false) == true
                                                    if (ok) {
                                                        val email = json?.optJSONObject("data")?.optString("email", "").orEmpty()
                                                        true to if (email.isNotBlank()) "Connected ($email)" else "TorBox key verified"
                                                    } else {
                                                        val detail = json?.optString("detail", "HTTP $code").orEmpty()
                                                        false to "TorBox error: $detail"
                                                    }
                                                }
                                            }.getOrElse {
                                                if (it is kotlinx.coroutines.CancellationException) throw it
                                                false to "Network error: ${it.message}"
                                            }
                                        }
                                    }
                                    val currentCleanKey = RealDebridProvider.sanitizeApiKey(
                                        when (selectedService) {
                                            DebridServiceOption.REAL_DEBRID -> realDebridKey
                                            DebridServiceOption.TORBOX -> torboxKey
                                        }
                                    )
                                    if (selectedService == requestService && currentCleanKey == cleanKey) {
                                        isVerifyingKey = false
                                        keyVerifyStatus = result
                                    }
                                    verifyJob = null
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("debrid_verify_key_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (isVerifyingKey) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    color = settingsColors.textPrimary,
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = "Checking...",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = settingsColors.textPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = appIcon(AppIconRole.VERIFIED),
                                    contentDescription = null,
                                    tint = settingsColors.textPrimary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Verify Account",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = settingsColors.textPrimary
                                )
                            }
                        }
                    }

                    SettingsExpandableVisibility(
                        visible = keyVerifyStatus != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        keyVerifyStatus?.let { (isOk, msg) ->
                            Text(
                                text = msg,
                                color = if (isOk) Color(0xFF22C55E) else settingsColors.danger,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            SettingsDivider()

            // Row 3: Priority selector
            Box(modifier = Modifier.fillMaxWidth()) {
                SettingsRow(
                    title = "Priority",
                    trailing = {
                        SettingsValueChevron(
                            value = priorityShortLabel,
                            colors = settingsColors
                        )
                    },
                    onClick = { isOrderDropdownExpanded = true }
                )

                UnifiedAnimatedDropdownMenu(
                    expanded = isOrderDropdownExpanded,
                    onDismissRequest = { isOrderDropdownExpanded = false },
                    containerColor = settingsColors.cardContainer,
                    shape = RoundedCornerShape(18.dp)
                ) {
                    val priorityOptions = remember {
                        listOf(
                            "AUTO" to "Auto (Instant cache)",
                            "REAL_DEBRID_FIRST" to "Real-Debrid first",
                            "TORBOX_FIRST" to "Torbox first"
                        )
                    }
                    priorityOptions.forEach { (key, label) ->
                        val isCurrentSelected = debridOrder == key ||
                            (key == "AUTO" && debridOrder != "REAL_DEBRID_FIRST" && debridOrder != "TORBOX_FIRST")
                        DropdownMenuItem(
                            text = {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 14.5.sp,
                                        color = settingsColors.textPrimary,
                                        fontWeight = if (isCurrentSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.padding(end = 14.dp)
                                    )
                                    SettingsRadioIndicator(
                                        selected = isCurrentSelected,
                                        colors = settingsColors
                                    )
                                }
                            },
                            onClick = {
                                onDebridOrderChange(key)
                                isOrderDropdownExpanded = false
                            },
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        SettingsFooterCaption(text = selectedService.tokenUrlHint)
    }
}

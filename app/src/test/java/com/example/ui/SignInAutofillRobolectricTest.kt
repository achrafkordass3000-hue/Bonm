package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.autofill.AutofillTree
import androidx.compose.ui.autofill.AutofillType
import androidx.compose.ui.platform.LocalAutofillTree
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.example.ui.components.DataBackupSection
import com.example.ui.theme.GoonyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SignInAutofillRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `autofill nodes are registered exclusively for Sign In fields and removed in Create Account mode`() {
        var capturedAutofillTree: AutofillTree? = null
        var submittedIdentifier = ""
        var submittedPassword = ""

        composeTestRule.setContent {
            GoonyTheme {
                capturedAutofillTree = LocalAutofillTree.current
                Box(
                    modifier = androidx.compose.ui.Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    DataBackupSection(
                        onExportJson = { "{}" },
                        onImportJson = { Result.success(0) },
                        supabaseSyncState = SupabaseSyncUiState(
                            isAuthenticated = false
                        ),
                        onSupabaseSignIn = { identifier, password ->
                            submittedIdentifier = identifier
                            submittedPassword = password
                        }
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        val tree = capturedAutofillTree
        assertNotNull("LocalAutofillTree must be present", tree)
        val signInNodes = tree!!.children.values.toList()
        assertEquals("Sign In mode should register exactly 2 autofill nodes", 2, signInNodes.size)

        val identifierNode = signInNodes.firstOrNull { node ->
            node.autofillTypes.contains(AutofillType.Username) &&
                node.autofillTypes.contains(AutofillType.EmailAddress)
        }
        val passwordNode = signInNodes.firstOrNull { node ->
            node.autofillTypes == listOf(AutofillType.Password)
        }
        assertNotNull("Username/Email autofill node must exist in Sign In mode", identifierNode)
        assertNotNull("Password autofill node must exist in Sign In mode", passwordNode)

        // Simulate Bitwarden filling both Sign In nodes
        composeTestRule.runOnIdle {
            identifierNode!!.onFill?.invoke("member@vault.test")
            passwordNode!!.onFill?.invoke("SuperSecret!99")
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("supabase_auth_submit_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()

        assertEquals("member@vault.test", submittedIdentifier)
        assertEquals("SuperSecret!99", submittedPassword)

        // Switch to Create Account mode -> Autofill nodes MUST be removed
        composeTestRule.onNodeWithTag("supabase_tab_signup")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        assertTrue(
            "Create Account mode must not register any autofill nodes, found: ${tree.children.values.map { it.autofillTypes }}",
            tree.children.isEmpty()
        )

        // Switch back to Sign In mode -> Autofill nodes are restored
        composeTestRule.onNodeWithTag("supabase_tab_signin")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        assertEquals("Returning to Sign In mode should restore 2 autofill nodes", 2, tree.children.size)

        // Manual input keeps submit flow working cleanly
        composeTestRule.onNodeWithTag("supabase_email_input")
            .performScrollTo()
            .performTextReplacement("alex_99")
        composeTestRule.onNodeWithTag("supabase_password_input")
            .performScrollTo()
            .performTextReplacement("MyPass123!")
        composeTestRule.onNodeWithTag("supabase_auth_submit_button")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        assertEquals("alex_99", submittedIdentifier)
        assertEquals("MyPass123!", submittedPassword)
    }
}

package com.citygo.app

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.citygo.app.ui.OriginDialog
import com.citygo.app.ui.UiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class OriginDialogDeviceTest {
    @get:Rule val device = createAndroidComposeRule<MainActivity>()

    @OptIn(ExperimentalTestApi::class)
    @Test fun savesAndReopensInPersianAndEnglishFromSignedOutSettings() {
        device.tap("Settings")
        device.tap("Persian")
        device.tap("بازگشت")
        checkEntry(Persian, checkClipboard = true)

        device.tap("تنظیمات")
        device.tap("انگلیسی")
        device.tap("Back")
        checkEntry(English, checkClipboard = false)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun checkEntry(labels: Labels, checkClipboard: Boolean) {
        device.tap(labels.title)
        device.assertDialog(labels)
        val field = device.urlField(labels)
        field.performTextReplacement(Example)
        device.assertUrlLayout(field, Example)

        if (checkClipboard) {
            field.performTextInputSelection(TextRange(0, Example.length))
            field.performSemanticsAction(SemanticsActions.CopyText)
            field.performTextClearance()
            field.performSemanticsAction(SemanticsActions.PasteText)
            field.assertTextContains(Example)
            field.performTextInputSelection(TextRange(Example.length))
            field.performKeyInput { pressKey(Key.DirectionLeft) }
            assertEquals(TextRange(Example.length - 1),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }

        field.performTextReplacement("not a URL")
        device.tap(labels.save)
        device.waitUntilExactlyOneExists(hasText(labels.invalid) and inDialog, 15_000)
        val unusedPort = ServerSocket(0).use { it.localPort }
        field.performTextReplacement("http://127.0.0.1:$unusedPort")
        device.tap(labels.save)
        device.waitUntilExactlyOneExists(hasText(labels.offline) and inDialog, 15_000)
        field.performTextReplacement(FixtureOrigin)
        device.tap(labels.save)
        device.waitUntilDoesNotExist(isDialog(), 15_000)

        device.activityRule.scenario.recreate()
        device.tap(labels.title)
        device.urlField(labels).assertTextContains(FixtureOrigin)
        device.tap(labels.cancel)
    }

    private companion object { const val FixtureOrigin = "http://127.0.0.1:8081" }
}

// Exercises the real dialog on a physical phone without changing its saved language, URL, or session.
@RunWith(AndroidJUnit4::class)
class OriginDialogLayoutTest {
    @get:Rule val device = createComposeRule()

    @Test fun appLocaleControlsDialogButNotUrlDirection() {
        val language = mutableStateOf(Persian)
        device.setContent {
            val labels = language.value
            val base = LocalConfiguration.current
            val context = LocalContext.current
            val configuration = remember(base, labels) {
                Configuration(base).apply { setLocale(Locale.forLanguageTag(labels.language)) }
            }
            val localized = remember(context, configuration) { context.createConfigurationContext(configuration) }
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides configuration,
                LocalLayoutDirection provides if (labels == Persian) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                MaterialTheme {
                    OriginDialog(UiState(originDraft = Example, error = "invalid_origin"), send = {})
                }
            }
        }

        for (labels in listOf(Persian, English)) {
            device.runOnIdle { language.value = labels }
            device.assertDialog(labels)
            device.onNode(hasText(labels.invalid) and inDialog).assertIsDisplayed()
            device.assertUrlLayout(device.urlField(labels), Example)
        }
    }
}

private const val Example = "http://127.0.0.1:8081/api/v1"
private val inDialog = hasAnyAncestor(isDialog())
private fun clickableText(value: String) = hasText(value) and hasClickAction() and isEnabled()

@OptIn(ExperimentalTestApi::class)
private fun ComposeTestRule.tap(label: String) {
    val action = clickableText(label)
    waitUntilExactlyOneExists(action, 15_000)
    onNode(action).performSemanticsAction(SemanticsActions.OnClick)
}
private fun ComposeTestRule.urlField(labels: Labels) = onNode(hasText(labels.title) and hasSetTextAction() and inDialog)

private fun ComposeTestRule.assertDialog(labels: Labels) {
    onNode(hasText(labels.title) and !hasSetTextAction() and inDialog).assertIsDisplayed()
    onNode(hasText(labels.hint) and inDialog).assertIsDisplayed()
    val save = onNode(clickableText(labels.save) and inDialog).getUnclippedBoundsInRoot()
    val cancel = onNode(clickableText(labels.cancel) and inDialog).getUnclippedBoundsInRoot()
    assertEquals(labels == Persian, save.left < cancel.left)
}

private fun ComposeTestRule.assertUrlLayout(field: SemanticsNodeInteraction, value: String) {
    val layouts = mutableListOf<TextLayoutResult>()
    field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
    val layout = layouts.single { it.layoutInput.text.text == value }
    assertEquals(TextDirection.Ltr, layout.layoutInput.style.textDirection)
    assertEquals(TextAlign.Left, layout.layoutInput.style.textAlign)
    assertEquals(ResolvedTextDirection.Ltr, layout.getParagraphDirection(0))
    assertEquals(0f, layout.getLineLeft(0), 1f)
}

private data class Labels(
    val language: String, val title: String, val hint: String, val save: String,
    val cancel: String, val invalid: String, val offline: String,
)

private val Persian = Labels(
    "fa", "نشانی سرور", "نشانی سرور را وارد کنید. برای آزمایش روی وای‌فای از نشانی شبکهٔ محلی استفاده کنید.",
    "بررسی و ذخیره نشانی", "انصراف", "نشانی معتبر سرور را وارد کنید.",
    "دسترسی به سرور سیتی‌گو ممکن نیست. اتصال و نشانی سرور را بررسی کنید.",
)
private val English = Labels(
    "en", "Backend URL", "Enter your server URL. For Wi-Fi testing, use the LAN address.",
    "Check and save URL", "Cancel", "Enter a valid server URL.",
    "CityGo cannot reach the server. Check your connection and backend address.",
)

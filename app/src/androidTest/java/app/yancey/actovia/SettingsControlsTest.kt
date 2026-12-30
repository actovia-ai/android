package app.yancey.actovia

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SettingsControlsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun longCatalogSearchSelectsIdEvenWithRepeatedNames() {
        val model = mutableStateOf("model-1")
        val catalog = (1..250).associate { "model-$it" to "Demo" }
        compose.setContent {
            ActoviaTheme {
                Picker(R.string.choose_model, model.value, catalog) { model.value = it }
            }
        }
        compose.onNodeWithText(compose.activity.getString(R.string.choose_model)).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("MODEL-249")
        compose.onNodeWithText("model-249").assertIsDisplayed().performClick()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.runOnIdle { assertEquals("model-249", model.value) }
    }

    @Test fun settingIsOneAccessibleSwitchAndDisablesDuringSave() {
        val saving = mutableStateOf(false)
        val enabled = mutableStateOf(true)
        compose.setContent {
            ActoviaTheme {
                SettingSwitch(R.string.haptics, enabled.value, !saving.value, icon = R.drawable.ic_haptic) {
                    enabled.value = it
                }
            }
        }
        val row = compose.onNode(isToggleable())
        row.assertIsOn().performClick()
        row.assertIsOff()
        compose.runOnIdle { saving.value = true }
        row.assertIsNotEnabled()
    }
}

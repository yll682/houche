package com.yll682.houche.ui.screens.settings

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.yll682.houche.R
import com.yll682.houche.core.City
import com.yll682.houche.ui.UiState
import com.yll682.houche.ui.theme.HoucheTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 关于正文不依赖城市地铁资料，切城后只移除已经不适用的地铁说明。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi", application = Application::class)
class SettingsAboutTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val quanzhou = City("quanzhou", "泉州市")
    private val xiamenData = SettingsData(
        city = City("11", "厦门市", code = "0592"),
        metroNote = "地铁在线接口暂不可用",
        metroSource = "厦门轨道交通公开站序资料"
    )

    @Test fun nonXiamenWithoutMetroDataShowsAboutTitleBodyAndOtherSettings() {
        compose.setContent { Content(SettingsData(city = quanzhou)) }

        assertOtherSettingsAreDisplayed()
        assertAboutIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.metro_source, ""), substring = true)
            .assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.metro_data_source, ""), substring = true)
            .assertDoesNotExist()
    }

    @Test fun xiamenShowsAboutBodyAlongsideBothMetroLines() {
        compose.setContent { Content(xiamenData) }

        assertAboutIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.metro_source, xiamenData.metroNote))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.metro_data_source, xiamenData.metroSource))
            .performScrollTo().assertIsDisplayed()
    }

    @Test fun switchingFromXiamenKeepsAboutBodyAndRemovesBothMetroLines() {
        var data by mutableStateOf(xiamenData)
        compose.setContent { Content(data) }
        assertAboutIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.metro_source, xiamenData.metroNote))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.metro_data_source, xiamenData.metroSource))
            .performScrollTo().assertIsDisplayed()

        compose.runOnIdle { data = SettingsData(city = quanzhou) }

        assertAboutIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.metro_source, xiamenData.metroNote))
            .assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.metro_data_source, xiamenData.metroSource))
            .assertDoesNotExist()
        compose.onNodeWithText(quanzhou.name).performScrollTo().assertIsDisplayed()
        assertOtherSettingsAreDisplayed()
    }

    @Composable private fun Content(data: SettingsData) {
        HoucheTheme {
            SettingsBody(
                state = UiState.Success(data),
                chooseCity = {},
                clearCache = {}
            )
        }
    }

    private fun assertAboutIsDisplayed() {
        compose.onNodeWithText(app.getString(R.string.about))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.about_text))
            .performScrollTo().assertIsDisplayed()
    }

    private fun assertOtherSettingsAreDisplayed() {
        listOf(
            R.string.default_city,
            R.string.clear_cache,
            R.string.refresh_interval,
            R.string.update_check
        ).forEach { title ->
            compose.onNodeWithText(app.getString(title)).performScrollTo().assertIsDisplayed()
        }
    }
}

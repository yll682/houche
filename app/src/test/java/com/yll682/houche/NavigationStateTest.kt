package com.yll682.houche

import android.app.Application
import androidx.lifecycle.ViewModelStore
import com.yll682.houche.core.City
import com.yll682.houche.ui.HomeTab
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NavigationStateTest {
    private val store = ViewModelStore()
    private val navigation = NavigationState().also { store.put("navigation", it) }
    private val city = City("11", "厦门市")

    @After fun clear() { store.clear() }

    @Test fun metroEntrySwitchesToMetroTabAndPreservesCity() {
        navigation.segment = HomeTab.FAVORITES
        navigation.cityVisible = true
        navigation.pendingMetroLine = "stale"

        navigation.metro("2", city)

        assertFalse(navigation.cityVisible)
        assertEquals(HomeTab.METRO, navigation.segment)
        assertEquals("2", navigation.pendingMetroLine)
        assertEquals("入口保留来源城市", city, navigation.metroCity)
    }

    @Test fun homeClearsPendingAndASecondMetroEntryReplacesTheOldTarget() {
        navigation.metro("2", city)
        assertEquals(city, navigation.metroCity)
        navigation.metro("3")
        assertEquals("3", navigation.pendingMetroLine)
        assertNull("无来源城市的新入口不沿用上次城市", navigation.metroCity)
        navigation.metro("2", city)
        navigation.home()
        assertEquals(HomeTab.BUS, navigation.segment)
        assertNull(navigation.pendingMetroLine)
        assertNull("回首页清空地铁来源城市", navigation.metroCity)
        navigation.segment = HomeTab.METRO
        assertNull("单纯切回地铁不重放旧目标", navigation.pendingMetroLine)
    }

    @Test fun metroEntryPreservesSourceCityWithoutChangingTheBusCity() {
        val source = City("beijing", "北京市")
        navigation.metro("2", source)
        assertEquals(source, navigation.metroCity)
        assertEquals("2", navigation.pendingMetroLine)
        navigation.segment = HomeTab.BUS
        navigation.segment = HomeTab.METRO
        assertEquals("切 Tab 保留明确来源", source, navigation.metroCity)
        navigation.home()
        assertNull(navigation.metroCity)
    }
}

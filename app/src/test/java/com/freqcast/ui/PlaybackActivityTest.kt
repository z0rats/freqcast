package com.freqcast.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.freqcast.R
import com.freqcast.data.AppDatabase
import com.freqcast.data.RadioStation
import com.freqcast.ui.playback.startCommandOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowToast

/**
 * [PlaybackActivity]'s intent handling: an App Shortcut's auto-play launch (and a later
 * `onNewIntent` re-launch) starts the requested station through the started-service command,
 * since the service isn't bound yet at that point - Robolectric never completes the bind, which is
 * exactly that "controller == null" path. Without a network it refuses and says so.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class PlaybackActivityTest {
    @get:Rule
    val composeTestRule = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private val launched = mutableListOf<ActivityController<PlaybackActivity>>()
    private var scenario: ActivityScenario<PlaybackActivity>? = null

    @Before
    fun clearDatabase() {
        val dao = AppDatabase.getDatabase(context).radioStationDao()
        runBlocking { dao.getAllStations().forEach { dao.deleteStation(it.id) } }
    }

    // AppCompatDelegate keeps live AppCompatActivities in a static list; one left undestroyed is
    // recreated (and crashes) when a later test in the JVM changes the app locale.
    @After
    fun destroyActivities() {
        scenario?.close()
        launched.forEach { it.pause().stop().destroy() }
    }

    private fun seed(vararg stations: RadioStation) {
        val dao = AppDatabase.getDatabase(context).radioStationDao()
        runBlocking { stations.forEach { dao.insertStation(it) } }
    }

    private fun settleUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "condition not met" }
            composeTestRule.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun skipButtonsVisible(): Boolean =
        composeTestRule
            .onAllNodes(hasContentDescription(context.getString(R.string.widget_next_station)))
            .fetchSemanticsNodes()
            .isNotEmpty()

    private fun launch(intent: Intent): ActivityController<PlaybackActivity> =
        Robolectric.buildActivity(PlaybackActivity::class.java, intent).setup().also { launched += it }

    private fun setOnline() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val capabilities =
            ShadowNetworkCapabilities.newInstance().also {
                shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, capabilities)
    }

    private fun intentFor(
        name: String,
        url: String,
        autoPlay: Boolean,
    ) = Intent(context, PlaybackActivity::class.java)
        .putExtra(PlaybackActivity.EXTRA_STATION_NAME, name)
        .putExtra(PlaybackActivity.EXTRA_STREAM_URL, url)
        .putExtra(PlaybackActivity.EXTRA_AUTO_PLAY, autoPlay)

    /** The next started-service intent that isn't the bind's own service start. */
    private fun nextStartCommand() =
        generateSequence { shadowOf(context as Application).nextStartedService }
            .mapNotNull { startCommandOf(it) }
            .firstOrNull()

    @Test
    fun `an auto-play launch starts the station right away`() {
        setOnline()
        seed(RadioStation(name = "Jazz FM", streamUrl = "https://jazz", sortOrder = 0))
        launch(intentFor("Jazz FM", "https://jazz", autoPlay = true))
        shadowOf(Looper.getMainLooper()).idle()

        val start = nextStartCommand()
        assertEquals("Jazz FM", start?.stationName)
        assertEquals("https://jazz", start?.streamUrl)
    }

    @Test
    fun `a plain launch just shows the station without starting it`() {
        setOnline()
        seed(RadioStation(name = "Jazz FM", streamUrl = "https://jazz", sortOrder = 0))
        launch(intentFor("Jazz FM", "https://jazz", autoPlay = false))
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(nextStartCommand())
    }

    @Test
    fun `a new auto-play intent switches to and starts the other station`() {
        setOnline()
        seed(
            RadioStation(name = "Jazz FM", streamUrl = "https://jazz", sortOrder = 0),
            RadioStation(name = "Rock FM", streamUrl = "https://rock", sortOrder = 1),
        )
        val controller =
            launch(intentFor("Jazz FM", "https://jazz", autoPlay = false))

        controller.newIntent(intentFor("Rock FM", "https://rock", autoPlay = true))
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("https://rock", nextStartCommand()?.streamUrl)
    }

    @Test
    fun `auto-play without a network refuses with a toast`() {
        seed(RadioStation(name = "Jazz FM", streamUrl = "https://jazz", sortOrder = 0))
        launch(intentFor("Jazz FM", "https://jazz", autoPlay = true))
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(nextStartCommand())
        assertEquals(context.getString(R.string.error_network), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `an auto-play launch for an unknown url does not start playback`() {
        setOnline()
        launch(intentFor("Other", "https://not-saved", autoPlay = true))
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(nextStartCommand())
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `skip buttons show when the library has two stations`() {
        setOnline()
        seed(
            RadioStation(name = "Jazz FM", streamUrl = "https://jazz", sortOrder = 0),
            RadioStation(name = "Rock FM", streamUrl = "https://rock", sortOrder = 1),
        )
        composeTestRule.mainClock.autoAdvance = false
        scenario = ActivityScenario.launch(intentFor("Jazz FM", "https://jazz", autoPlay = false))
        settleUntil { skipButtonsVisible() }
        composeTestRule.onNodeWithContentDescription(context.getString(R.string.widget_previous_station)).assertExists()
    }

    @Test
    fun `skip buttons stay hidden when the library has one station`() {
        setOnline()
        seed(RadioStation(name = "Jazz FM", streamUrl = "https://jazz", sortOrder = 0))
        composeTestRule.mainClock.autoAdvance = false
        scenario = ActivityScenario.launch(intentFor("Jazz FM", "https://jazz", autoPlay = false))
        settleUntil {
            composeTestRule.onAllNodes(hasText("Jazz FM")).fetchSemanticsNodes().isNotEmpty()
        }
        repeat(20) {
            composeTestRule.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        composeTestRule
            .onNodeWithContentDescription(
                context.getString(R.string.widget_next_station),
            ).assertDoesNotExist()
    }

    @Test
    fun `an unbound next skip starts the following library station`() {
        setOnline()
        seed(
            RadioStation(name = "Jazz FM", streamUrl = "https://jazz", sortOrder = 0),
            RadioStation(name = "Rock FM", streamUrl = "https://rock", sortOrder = 1),
        )
        composeTestRule.mainClock.autoAdvance = false
        scenario = ActivityScenario.launch(intentFor("Jazz FM", "https://jazz", autoPlay = false))
        settleUntil { skipButtonsVisible() }
        composeTestRule.onNodeWithContentDescription(context.getString(R.string.widget_next_station)).performClick()
        settleUntil { nextStartCommand()?.streamUrl == "https://rock" }
    }
}

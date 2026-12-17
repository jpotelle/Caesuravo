package com.kt.caesuravo.feature.reader

import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.core.view.descendants
import com.kt.caesuravo.core.resources.R
import com.kt.caesuravo.reader.api.Locator
import com.kt.caesuravo.reader.api.TocEntry
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h568dp")
class ReadAloudAccessibilityTest {
    @Test
    fun chapterActionsWorkAtDoubleTextSizeWithRepeatedContentsLinks() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val events = mutableListOf<String>()
            val host = activity.get()
            val state = ReaderUiState.Loaded(
                "Book",
                toc = listOf("one", "one", "two", "three").map { TocEntry(it, it) },
                currentLocator = Locator("position", "two", .5f, "two"),
            )
            host.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    ContentsPanel(state) { events += it }
                }
            }
            shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
            val decor = host.window.decorView as ViewGroup
            val root = decor.descendants.filterIsInstance<RootForTest>().first()
            fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodes)
            val tree = nodes(root.semanticsOwner.rootSemanticsNode)
            for (label in listOf(R.string.reader_previous_chapter, R.string.reader_next_chapter)) {
                val control = tree.single { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == host.getString(label) } == true
                }
                val bounds = control.boundsInWindow
                assertTrue(bounds.width > 0 && bounds.height > 0 && bounds.right <= decor.width && bounds.left >= 0)
                assertTrue(control.config[SemanticsActions.OnClick].action!!.invoke())
            }
            assertEquals(listOf("one", "three"), events)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun largeTextKeepsAllFiveActionsInViewAndNamesTheSleepTimer() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val events = mutableListOf<String>()
            val host = activity.get()
            val progress = MutableStateFlow(.25f)
            host.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    ReadAloudBar(
                        state = ReadAloudState(active = true, playing = true, playWhenReady = true, sleepTimerMinutes = 15,
                            canPlayPreviousSegment = true, canSkipCurrentSegment = true, canRepeatSegment = true),
                        chapterProgress = progress, hasFurthestCheckpoint = true, onResumeFromFurthest = {},
                        onPreviousSegment = { events += "previous" }, onRepeatSegment = { events += "repeat" },
                        onTogglePlayback = { events += "pause" }, onNextSegment = { events += "next" },
                        onStop = { events += "stop" }, onRateChange = {}, onPitchChange = {}, onCycleSleepTimer = {},
                    )
                }
            }
            shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
            val decor = host.window.decorView as ViewGroup
            val root = decor.descendants.filterIsInstance<RootForTest>().first()
            fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodes)
            val tree = nodes(root.semanticsOwner.rootSemanticsNode)
            val labels = listOf(R.string.reader_narration_previous, R.string.reader_narration_repeat,
                R.string.reader_read_aloud_pause, R.string.reader_narration_next, R.string.reader_read_aloud_stop)
            for (label in labels) {
                val control = tree.single {
                    it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(host.getString(label)) == true
                }
                val bounds = control.boundsInWindow
                assertTrue(bounds.width > 0 && bounds.height > 0 && bounds.right <= decor.width && bounds.left >= 0)
                assertTrue(control.config[SemanticsActions.OnClick].action!!.invoke())
            }
            assertEquals(listOf("previous", "repeat", "pause", "next", "stop"), events)
            assertTrue(tree.any {
                it.config.getOrNull(SemanticsProperties.StateDescription) == host.getString(R.string.listen_sleep_on, 15)
            })
        } finally {
            activity.pause().stop().destroy()
        }
    }
}

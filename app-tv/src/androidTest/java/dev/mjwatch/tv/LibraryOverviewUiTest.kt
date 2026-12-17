@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package dev.mjwatch.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.*

class LibraryOverviewUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val config = Config(connectionMode = "managed", managedUrl = "https://127.0.0.1:1",
        serverId = "library-overview", userId = "viewer", theme = "dark")
    private val movie = Metadata("tmdb:movie:91001", "Продолжаемый фильм", null, "Описание фильма", year = 2023)
    private val series = Metadata("tmdb:tv:91002", "Отложенный сериал", null, null, kind = "tv", year = 2024)

    @get:Rule(order = 0) val seed = object : org.junit.rules.ExternalResource() {
        override fun before() = runBlocking {
            val context = instrumentation.targetContext
            context.getSharedPreferences("updates", 0).edit().putBoolean("automatic", false).commit()
            Settings(context).handleLegacyHistory()
            Settings(context).save(config)
            Settings(context).destination("library")
            val db = Room.databaseBuilder(context, WatchDatabase::class.java, "watch.db")
                .addMigrations(*WatchDatabase.MIGRATIONS).build()
            try {
                val dao = db.syncDao()
                dao.clearEntities(config.scope)
                dao.clearOutbox(config.scope)
                dao.put(SyncCursor(config.scope, "fixture", 1))
                for (title in listOf(movie, series)) {
                    db.dao().put(CachedMetadata("${config.scope}:${title.id}", title.json(), System.currentTimeMillis()))
                }
                val opening = LibraryEntry("fixture:movie", movie.title, "Fixture", 10, metadataId = movie.id)
                val favorite = LibraryEntry(series.id, series.title, "TMDB", bookmarked = true, metadataId = series.id)
                val progress = Progress("fixture:movie|movie.mkv", opening.id, 1, "movie.mkv", 50_000, 120_000, 10, false)
                val rating = JSONObject().put("movie", JSONObject(movie.json())).put("score", 9).put("ratedAt", 100)
                dao.pull(config.scope, listOf(
                    SyncEntity(config.scope, "opening", opening.id, opening.syncJson().toString(), 1),
                    SyncEntity(config.scope, "favorite", favorite.id, favorite.syncJson().toString(), 1),
                    SyncEntity(config.scope, "progress", progress.key, progress.syncJson().toString(), 1),
                    SyncEntity(config.scope, "rating", movie.id, rating.toString(), 1),
                ), SyncCursor(config.scope, "fixture", 1))
            } finally { db.close() }
        }
    }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    @Test fun overviewShowsSyncedRatingsAndReturnsFocusFromFullTop() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchModel::class.java] }
        compose.waitUntil(10000) { model.state.value.page == "library" && model.scopedLibrary.value.entries.size == 2 }
        val overview = compose.onNodeWithTag("library-overview").assertIsDisplayed()
        val resume = compose.onNodeWithTag("library-fixture:movie").assertIsDisplayed()
        val watchLater = compose.onNodeWithTag("library-${series.id}").assertIsDisplayed()
        val resumeBounds = resume.getUnclippedBoundsInRoot()
        val watchLaterBounds = watchLater.getUnclippedBoundsInRoot()
        Assert.assertTrue(watchLaterBounds.left > resumeBounds.right)
        Assert.assertEquals(resumeBounds.top, watchLaterBounds.top)
        resume.performSemanticsAction(SemanticsActions.RequestFocus)
        resume.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        watchLater.assertIsFocused()
        capture("overview")
        overview.performScrollToNode(hasTestTag("rated-${movie.id}"))
        compose.onNodeWithText("9/10").assertIsDisplayed()
        capture("top")

        overview.performScrollToNode(hasTestTag("open-library-top"))
        val openTop = compose.onNodeWithTag("open-library-top")
        openTop.performSemanticsAction(SemanticsActions.RequestFocus)
        openTop.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitUntil(5000) { model.state.value.page == "library-top" }
        val rated = compose.onNodeWithTag("rated-${movie.id}").assertIsDisplayed()
        rated.performSemanticsAction(SemanticsActions.RequestFocus)
        rated.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitUntil(5000) { model.state.value.page == "detail" }

        val remote = UiDevice.getInstance(instrumentation)
        remote.pressBack()
        compose.waitUntil(5000) { model.state.value.page == "library-top" }
        rated.assertIsFocused()
        remote.pressBack()
        compose.waitUntil(5000) { model.state.value.page == "library" }
        openTop.assertIsFocused()
    }

    @Test fun ratingFocusPreviewsScoreUntilConfirmed() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchModel::class.java] }
        compose.waitUntil(10000) { model.scopedLibrary.value.entries.size == 2 }
        compose.runOnIdle { model.metadata(movie) }
        compose.onNodeWithTag("detail-rate").performClick()
        val saved = compose.onNodeWithTag("rating-score-9")
        val preview = compose.onNodeWithTag("rating-score-8")
        compose.waitUntil(5000) { compose.onAllNodes(isFocused() and hasTestTag("rating-score-9")).fetchSemanticsNodes().isNotEmpty() }
        saved.performKeyInput { pressKey(Key.DirectionLeft) }
        preview.assertIsFocused().assertIsNotSelected()
        saved.assertIsSelected()
        compose.onNodeWithTag("rating-preview").assertContentDescriptionEquals("8 из 10")
        capture("rating-preview")
        preview.performKeyInput { pressKey(Key.DirectionCenter) }
        preview.assertIsSelected()
        compose.onNodeWithTag("rating-save").performClick()
        compose.onNodeWithText("Моя оценка · 8/10").assertIsDisplayed()
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureLibrary") != "true") return
        val screenshot = File(instrumentation.targetContext.getExternalFilesDir(null), "library-$name.png")
        Assert.assertTrue(UiDevice.getInstance(instrumentation).takeScreenshot(screenshot))
    }
}

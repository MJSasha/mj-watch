@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.tv

import androidx.compose.ui.test.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.playback.PlaybackActivity
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SeriesResumeUiTest {
    private val hash="08ada5a7a6183aae1e09d831df6748d566095a10"
    private val config=Config(connectionMode="managed",managedUrl="https://127.0.0.1:1",serverId="series-resume",userId="fixture",demo=true)
    private val metadata=Metadata("tmdb:tv:777777","Сериал для продолжения",null,null,kind="tv")
    private val release=Release("fixture:series","Series S01","Fixture",hash,"magnet:?xt=urn:btih:$hash")
    private val files=listOf(TorrentFile(3,"Series.S01E01.mp4",2400000),TorrentFile(17,"Series.S01E07.mp4",2400000))
    private val saved=Progress(contentKey(hash,files[1].path,files[1].size),release.id,17,files[1].path,4000,12000,2,false)
    @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource(){override fun before()=runBlocking {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
        Settings(c).handleLegacyHistory();Settings(c).save(config);Settings(c).destination("history")
        SecretStore(c).put("release:${config.scope}:${release.id}",release.json())
        val db=Room.databaseBuilder(c,WatchDatabase::class.java,"watch.db").addMigrations(*WatchDatabase.MIGRATIONS).build()
        try {
            db.syncDao().clearEntities(config.scope);db.syncDao().clearOutbox(config.scope)
            db.syncDao().put(SyncCursor(config.scope,"fixture",1))
            db.dao().put(CachedMetadata("${config.scope}:${metadata.id}",metadata.json(),System.currentTimeMillis()))
            for(e in listOf(LibraryEntry(metadata.id,metadata.title,"TMDB",1,metadataId=metadata.id),LibraryEntry(release.id,release.title,"Fixture",2,metadataId=metadata.id)))
                db.syncDao().put(SyncEntity(config.scope,"opening",e.id,e.syncJson().toString(),1))
            val first=files.first()
            val old=saved.copy(key=contentKey(hash,first.path,first.size),fileId=first.serverFileId,path=first.path,updatedAt=1)
            for(position in listOf(old,saved))
                db.syncDao().put(SyncEntity(config.scope,"progress",position.key,position.syncJson().toString(),1))
        } finally {db.close()}
    }}
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    @Test fun continueSeriesStartsSavedEpisodeAtSavedPosition()=resumeSeries(false)
    @Test fun syncedSeriesResumesWithoutDeviceLocalReleaseLink()=resumeSeries(true)
    @Test fun expiredReleaseLinkFallsBackToSavedTorrent()=resumeSeries(false,expiredLink=true)
    @Test fun completedLatestEpisodeDoesNotResumeAnOlderEpisode() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val db=Room.databaseBuilder(c,WatchDatabase::class.java,"watch.db")
            .addMigrations(*WatchDatabase.MIGRATIONS).enableMultiInstanceInvalidation().build()
        try {
            val completed=saved.copy(completed=true)
            runBlocking {db.syncDao().put(SyncEntity(config.scope,"progress",completed.key,completed.syncJson().toString(),2))}
            lateinit var model:WatchModel
            compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
            compose.waitUntil(10000) {model.scopedLibrary.value.positions.contains(completed)}
            Assert.assertTrue(model.scopedLibrary.value.unfinishedTitleKeys.isEmpty())
            compose.runOnIdle {model.restore(LibraryEntry(metadata.id,metadata.title,"TMDB",metadataId=metadata.id))}
            compose.waitUntil(10000) {model.state.value.page=="detail"}
            compose.onNodeWithTag("detail-resume").assertDoesNotExist()
            compose.onNodeWithTag("detail-choose-episode").assertIsDisplayed()
        } finally {db.close()}
    }
    @Test fun unavailableLegacyReleaseShowsAnErrorOnTheDetailScreen() {
        lateinit var model:WatchModel
        compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
        compose.waitUntil(10000) {model.scopedLibrary.value.positions.isNotEmpty()}
        model.secrets.put("release:${config.scope}:${release.id}","")
        compose.onNodeWithText(metadata.title).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithText(metadata.title).performKeyInput {pressKey(Key.DirectionCenter)}
        compose.waitUntil(10000) {model.state.value.page=="detail"}
        compose.runOnIdle {model.resume(saved.copy(key="legacy-key"))}
        compose.waitUntil(10000) {!model.state.value.busy&&model.state.value.message.isNotBlank()}
        compose.waitUntil(5000) {runCatching {compose.onNodeWithText("Сохранённая раздача недоступна. Выберите другую.").assertIsDisplayed();true}.getOrDefault(false)}
        compose.onNodeWithTag("detail-sources").assertIsDisplayed()
    }
    private fun resumeSeries(withoutLocalLink:Boolean,expiredLink:Boolean=false) {
        lateinit var model:WatchModel
        compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
        compose.waitUntil(10000) {model.scopedLibrary.value.positions.isNotEmpty()}
        // Supply local files/MP4 at the network boundary; exercise the real resume and player code.
        val gateway=object:StreamGateway {
            override suspend fun check()="fixture"
            override suspend fun add(release:Release):TorrentHandle {
                if (release.download != null) throw HttpFailure(404)
                Assert.assertEquals(this@SeriesResumeUiTest.release.magnet,release.magnet)
                return TorrentHandle("fixture-handle",files,hash)
            }
            override suspend fun status(hash:String)=TorrentHandle("fixture-handle",files,this@SeriesResumeUiTest.hash)
            override fun stream(handle:TorrentHandle,file:TorrentFile)=StreamRequest("asset:///demo.mp4")
        }
        compose.runOnIdle {
            WatchModel::class.java.getDeclaredField("cachedConfig").apply {isAccessible=true}.set(model,config)
            WatchModel::class.java.getDeclaredField("cachedRepositories").apply {isAccessible=true}.set(model,DemoReleases to gateway)
        }
        if(withoutLocalLink||expiredLink)model.secrets.put("release:${config.scope}:${release.id}",
            if(expiredLink)release.copy(magnet=null,download="https://example.invalid/expired").json() else "")
        compose.onNodeWithText(metadata.title).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithText(metadata.title).performKeyInput {pressKey(Key.DirectionCenter)}
        compose.waitUntil(10000) {model.state.value.page=="detail"}
        compose.onNodeWithText("Продолжить · серия 7").assertIsDisplayed()
        compose.onNodeWithTag("detail-resume").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("detail-resume").performKeyInput {pressKey(Key.DirectionCenter)}
        val i=InstrumentationRegistry.getInstrumentation()
        var player:PlaybackActivity?=null
        compose.waitUntil(15000) {
            i.runOnMainSync {player=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<PlaybackActivity>().firstOrNull {it.firstFrameSeen}}
            player!=null
        }
        i.runOnMainSync {
            val a=player!!
            Assert.assertEquals(saved.path,a.intent.getStringExtra("path"))
            val exo=PlaybackActivity::class.java.getDeclaredField("player").apply {isAccessible=true}.get(a) as Player
            Assert.assertTrue("Saved position: ${exo.currentPosition}",exo.currentPosition>=saved.positionMs)
            a.finish()
        }
    }
}

package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.mjwatch.core.*
import dev.mjwatch.playback.PlaybackActivity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class LibrarySection(val route: String, private val titleId: Int) {
    Continue("library-continue", R.string.watch_continue),
    WatchLater("library-watch-later", R.string.watch_watchlist),
    Top("library-top", R.string.watch_my_ratings),
    Downloads("library-downloads", R.string.watch_downloads),
    History("library-history", R.string.watch_history);

    val title get() = appText(titleId)

    companion object {
        fun fromRoute(page: String) = entries.firstOrNull { it.route == page }
    }
}

enum class PlaybackPreparation { Finding, Choosing, Connecting }

data class AccountLogin(val returnPage: String, val target: SavedAccount? = null)

data class WatchState(val initializing:Boolean=true,val legacyHistoryRecords:Int=0,val page:String="home", val query:String="", val results:List<Release> = emptyList(),
    val catalogSection:CatalogSection=CatalogSection.FOR_YOU,val catalog:List<Metadata> = emptyList(),val catalogBusy:Boolean=false,val catalogMessage:String="",val metadataCached:Boolean=false,val more:Boolean=false, val metadata:List<Metadata> = emptyList(), val selectedMetadata:Metadata?=null,val resumePath:String?=null,val resumeNext:Boolean=false,val releaseSeason:Int?=null,val releaseEpisode:Int?=null, val selected:Release?=null,val handle:TorrentHandle?=null,val busy:Boolean=false,val message:String="",val failures:List<String> = emptyList(),
    val episodeTargetId:String?=null,val episodeDownload:Boolean=false, val chooseEpisodes:Boolean=false,
    val nextReleaseCursor:String?=null,val loadingMore:Boolean=false,
    val preparation:PlaybackPreparation=PlaybackPreparation.Connecting,val automaticFileId:Int?=null,
    val remotePlayback:Boolean=false,val downloadSelection:Boolean=false,val removed:LibraryRemoval?=null,val originPage:String="home", val config:Config=Config(),val configured:Boolean=false,val focusKey:String="",
    val accountLogin: AccountLogin? = null)
data class LibraryRemoval(
    val profileKey:String,
    val entries:List<LibraryEntry>,
    val bookmarks:Boolean,
    val history:List<SyncEntity>,
)

internal val WatchState.hasAutomaticFileRequest get() = resumePath != null || automaticFileId != null

class WatchModel(app:Application): AndroidViewModel(app) {
    private var cachedEpisodeCatalog: EpisodeCatalog? = null
    internal fun episodeCatalog(id: String, config: Config): EpisodeCatalog =
        cachedEpisodeCatalog?.takeIf { it.id == id && it.config == config }
            ?: EpisodeCatalog(id, config).also { cachedEpisodeCatalog = it }

    val isTv=app.packageName.endsWith(".tv")
    val remote=dev.mjwatch.playback.RemotePlaybackService.state
    private val playbackPreferences = app.getSharedPreferences("playback-preferences", 0)

    val canStartPlayback get()=isTv||!state.value.remotePlayback||remote.value.canLaunch&&remote.value.profileKey==state.value.config.profileKey
    val updates=UpdateManager(app,viewModelScope)
    private val settings=Settings(app)
    val diagnostics=Diagnostics.get(app)
    val secrets=SecretStore(app)
    private val db=WatchDatabase.get(app)
    val dao=db.dao()
    internal val titleRatings=TitleRatings(app,db.syncDao())
    data class LibrarySnapshot(val context:String="",val entries:List<LibraryEntry> = emptyList(),val positions:List<Progress> = emptyList(),val metadata:Map<String,Metadata> = emptyMap()) {
        val titles=libraryTitles(entries,metadata)
        val watchLater = titles.watchLaterTitles()
        val latestProgress:Map<String,Progress> = buildMap {
            for(position in positions) {
                if (!position.completed && position.positionMs <= 0) continue
                val current=get(position.releaseId)
                if(current==null||position.updatedAt>current.updatedAt) put(position.releaseId,position)
            }
        }
        val continuingTitleKeys=titles.filter {it.canContinue(latestProgress)}.mapTo(HashSet()) {it.key}
    }
    private data class LibraryRows(val entries: List<LibraryEntry>, val positions: List<Progress>)

    private fun libraryRows(c: Config): Flow<LibraryRows> {
        if (c.demo) return dao.library().map { rows ->
            LibraryRows(rows.filter { it.bookmarked && it.id.startsWith("demo:") }.map { it.copy(openedAt = 0) }, emptyList())
        }
        return db.syncDao().libraryEntities(c.scope).distinctUntilChanged().map { rows ->
            val positions = rows.filter { it.kind == "progress" }.mapNotNull { runCatching { it.progress() }.getOrNull() }
            LibraryRows(managedLibraryEntries(rows), positions)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val scopedLibrary: StateFlow<LibrarySnapshot> = settings.config.distinctUntilChangedBy { it.profileKey }.flatMapLatest { c ->
        if (!c.historyEnabled && !c.demo) return@flatMapLatest flowOf(LibrarySnapshot(c.profileKey))
        val namespace = c.scope.ifBlank { c.profileKey }
        // Observe changes without materializing the entire catalogue or another account's cache.
        combine(libraryRows(c), db.invalidationTracker.createFlow("metadataCache")) { rows, _ ->
            val ids = rows.entries.mapNotNull { it.metadataId }.distinct()
            val artworkKeys = ids.filter { it.startsWith("tmdb:tv:") }.map { "$namespace:artwork:$it" }
            val cached = dao.metadataById(ids.map { "$namespace:$it" } + artworkKeys)
            val metadata = ids.mapNotNull { id ->
                val title = cached["$namespace:$id"]?.let { runCatching { metadataFromJson(it.json) }.getOrNull() }
                val details = cached["$namespace:artwork:$id"]?.let { runCatching { metadataFromJson(it.json) }.getOrNull() }
                val item = if (title == null || details == null || details.seasonPosters.isEmpty()) title ?: details
                    else title.copy(seasonPosters = details.seasonPosters, animation = details.animation,
                        originalLanguage = details.originalLanguage)
                item?.let { id to it }
            }.toMap()
            LibrarySnapshot(c.profileKey, rows.entries, rows.positions, metadata)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibrarySnapshot())
    val library:StateFlow<List<LibraryEntry>> =scopedLibrary.map {it.entries}.stateIn(viewModelScope,SharingStarted.Eagerly,emptyList())
    val progress:StateFlow<List<Progress>> =scopedLibrary.map {it.positions}.stateIn(viewModelScope,SharingStarted.Eagerly,emptyList())
    private val mutable=MutableStateFlow(WatchState())
    val state=mutable.asStateFlow()
    val managed=ManagedController(app,viewModelScope,settings,secrets,db,updates,{state.value.accountLogin}){state.value.config}
    val invitation=InvitationController(app,viewModelScope,secrets,managed,{state.value.config})
    fun openRemoteContent(releaseId:String,title:String,metadataId:String) {
        viewModelScope.launch {
        if (!state.first { !it.initializing }.config.historyEnabled) return@launch
        if(metadataId.matches(Regex("tmdb:(movie|tv):[0-9]+")))metadata(Metadata(metadataId,title,null,null,kind=if(metadataId.startsWith("tmdb:tv:"))"tv" else "movie"))
        else if(releaseId.isNotBlank())open(Release(releaseId,title,"MJWatch"))
        }
    }
    fun openReleaseNotification(profile: String, id: String, title: String, season: Int, episode: Int) {
        if (!id.matches(Regex("tmdb:(movie|tv):[0-9]+"))) return
        viewModelScope.launch {
            val config = state.first { !it.initializing }.config
            if (!config.historyEnabled || profile != config.profileKey) return@launch
            val kind = id.split(':')[1]
            val item = withContext(Dispatchers.IO) {
                val namespace = config.scope.ifBlank { config.profileKey }
                dao.metadata("$namespace:$id")?.let { runCatching { metadataFromJson(it.json) }.getOrNull() }
            } ?: Metadata(id, title, null, null, kind)
            if (state.value.config.profileKey != profile) return@launch
            metadata(item, cache = false)
            if (kind == "tv" && season > 0 && episode > 0) findSeriesReleases(item, season, episode)
        }
    }
    private val pendingPartyLink = MutableStateFlow<Result<WatchPartyInvitation>?>(null)
    internal val partyLink = pendingPartyLink.asStateFlow()
    internal fun consumePartyLink(link: Result<WatchPartyInvitation>) { pendingPartyLink.compareAndSet(link, null) }

    fun openAppLink(raw: String) {
        when {
            isSharedTitleLink(raw) -> decodeSharedTitleLink(raw)?.let(::openSharedTitle)
            isWatchPartyInvitation(raw) -> pendingPartyLink.value = runCatching { decodeWatchPartyInvitation(raw) }
            else -> openInvitation(raw)
        }
    }

    private fun openSharedTitle(shared: SharedTitle) {
        viewModelScope.launch {
            val current = state.first { !it.initializing }
            if (!current.configured) { page("connection-choice"); return@launch }
            val id = shared.id
            val kind = shared.kind
            val demo = if (current.config.demo) DemoReleases.items.firstOrNull { it.id == id } else null
            when {
                demo != null -> open(demo, metadata = null, record = false)
                id != null && kind != null && id.startsWith("tmdb:") -> {
                    val config = current.config
                    val namespace = config.scope.ifBlank { config.profileKey }
                    val cached = withContext(Dispatchers.IO) {
                        listOf("$namespace:artwork:$id", "$namespace:detail:$id", "$namespace:$id")
                            .firstNotNullOfOrNull { key ->
                                dao.metadata(key)?.let { runCatching { metadataFromJson(it.json) }.getOrNull() }
                                    ?.takeIf { it.id == id }
                            }
                    }
                    if (state.value.config != config) return@launch
                    val item = cached ?: Metadata(id, shared.title, null, null, kind, shared.year)
                    metadata(item, cache = false, record = false)
                }
                else -> search(shared.title)
            }
        }
    }

    fun openInvitation(raw:String){invitation.open(raw);page("invitation-register")}
    private var cachedConfig:Config?=null
    @Volatile private var cachedRepositories:Pair<ReleaseRepository,StreamGateway>?=null
    private var catalogJob:Job?=null
    private var work:Job?=null; private var generation=0;private var pageIndex=0
    private fun update(block:(WatchState)->WatchState) { mutable.update(block) }
    init {viewModelScope.launch {
        dao.pruneMetadata()
        if(!settings.legacyHistoryHandled.first()){val records=dao.library().first().count {it.openedAt>0}+dao.progress().first().size;update {it.copy(legacyHistoryRecords=records)}}
        var first=true;var catalogSource:Pair<String,String>?=null
        combine(settings.config,settings.destination) {c,d->c to d}.collect {(c,d) ->
            val changed=state.value.config.profileKey!=c.profileKey
            if(changed){
                tvSearchOrigin=null
                detailOrigin=null
                this@WatchModel.cancel()
                catalogJob?.cancel()
                cachedRepositories=null
                titleReleaseSearch=null
                automaticPlayback=null
                pageIndex=0
            }
            update { old ->
                val page = when {
                    first && old.page != "invitation-register" -> if (c.demo || c.historyEnabled) d else "connection-choice"
                    !first && changed && c.historyEnabled -> "home"
                    else -> old.page
                }
                val next = if (changed) WatchState(legacyHistoryRecords=old.legacyHistoryRecords) else old
                next.copy(initializing=false, config=c, configured=c.demo||c.historyEnabled, page=page)
            }
            val source=c.connectionKey
            if(catalogSource!=source) {catalogSource=source;refreshCatalog()}
            first=false
        }
    }}
    init {viewModelScope.launch {
        combine(settings.config.distinctUntilChangedBy { it.connectionKey },scopedLibrary) {c,snapshot->Triple(c,snapshot.context,snapshot.entries.mapNotNull {it.metadataId}.distinct())}.distinctUntilChanged().collectLatest {(c,context,ids)->
            if (context != c.profileKey || !c.historyEnabled || ids.isEmpty()) return@collectLatest
            withContext(Dispatchers.IO) {
                val repository = metadataRepository(c)
                for (id in ids) {
                    try { repository.details(id, refreshIncomplete = true) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Cached titles remain available offline. */ }
                }
            }
        }
    }}
    init {viewModelScope.launch {
        remote.map {if(it.connected)it.target?.let {t->t.id+":"+t.instance} else null}.distinctUntilChanged().drop(1).collect {
            if(!isTv&&state.value.remotePlayback&&state.value.page in setOf("preparing","files")) {cancel();update {s->s.copy(page="detail",message=appText(R.string.watch_the_target_changed_start_playback_on_the))}}
        }
    }}
    fun preferencesChanged(){val c=state.value.config;val prefs=getApplication<Application>().getSharedPreferences("playback-preferences",0);managed.storePreferences(c);if(c.historyEnabled)viewModelScope.launch(Dispatchers.IO){managed.record(c,"preferences","profile",org.json.JSONObject().put("quality",prefs.getString("quality","Все")).put("audioLanguage",prefs.getString("audio-language",null)).put("subtitleLanguage",if(prefs.getBoolean("subtitles-off",false))"off" else prefs.getString("subtitle-language",null)))}}
    private var continueOrigin = "library"

    fun addAccount(target: SavedAccount? = null) {
        detailOrigin = null
        cancel()
        update { it.copy(page="managed-login", message="", accountLogin=AccountLogin(it.page, target)) }
    }

    fun page(page:String) {
        if (page == LibrarySection.Continue.route) {
            continueOrigin = if (state.value.page == "home") "home" else "library"
        }
        detailOrigin=null
        cancel()
        showPage(page)
    }

    // Episode/release lookup reuses the search pipeline. Keep its results separate from the TV search screen.
    private var tvSearchOrigin:Pair<Int,WatchState>?=null
    private fun rememberTvSearch(focusKey:String) {
        val current=state.value
        if(isTv&&current.page=="search") tvSearchOrigin=pageIndex to current.copy(focusKey=focusKey)
    }
    private fun showPage(page:String) {
        val search=tvSearchOrigin.takeIf {page=="search"}
        if(search!=null) {
            tvSearchOrigin=null
            pageIndex=search.first
        }
        update {current->
            val base=current.copy(page=page,message="",accountLogin=null)
            search?.second?.let { previous->
                base.copy(query=previous.query,results=previous.results,metadata=previous.metadata,metadataCached=previous.metadataCached,
                    more=previous.more,nextReleaseCursor=previous.nextReleaseCursor,failures=previous.failures,message=previous.message,
                    focusKey=previous.focusKey,selected=null,selectedMetadata=null)
            } ?: base
        }
        if(page in setOf("home","search","library","history","settings")) viewModelScope.launch {settings.destination(page)}
    }
    fun openDownloads() {
        if(isTv) return
        page(LibrarySection.Downloads.route)
        viewModelScope.launch {settings.destination("library")}
    }
    internal fun openDownloadedMovie(item: OfflineDownload) {
        cancel()
        val config = state.value.config
        val token = generation
        work = viewModelScope.launch {
            val title = item.metadataId?.let { id ->
                val cached = withContext(Dispatchers.IO) {
                    val namespace = config.scope.ifBlank { config.profileKey }
                    val row = dao.metadata("$namespace:$id")
                    row?.let { runCatching { metadataFromJson(it.json) }.getOrNull() }
                }
                cached ?: Metadata(id, item.title, null, null)
            }
            val release = if (title == null) withContext(Dispatchers.IO) {
                val raw = secrets.get("release:${config.scope}:${item.releaseId}")
                runCatching { releaseFromJson(raw) }.getOrNull() ?: Release(item.releaseId, item.title, "")
            } else null
            if (token != generation || state.value.config.profileKey != config.profileKey) return@launch
            if (title != null) metadata(title, cache = false, record = false)
            else if (release != null) open(release, metadata = null, record = false)
        }
    }

    private val _downloadQueued = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val downloadQueued = _downloadQueued.asSharedFlow()
    internal fun finishDownload() {
        playerClosed()
        _downloadQueued.tryEmit(Unit)
    }
    fun back() {
        if(state.value.page=="invitation-register"){if(invitation.state.value.busy)return;invitation.dismiss()}
        val s=state.value;cancel()
        if(s.page in setOf("preparing","files") && detailOrigin!=null) {
            playerClosed()
            return
        }
        if(s.page in setOf("preparing","files")&&s.hasAutomaticFileRequest) clearAutomaticFileRequest("")
        s.accountLogin?.let { showPage(it.returnPage); return }
        val target=when {!s.configured->"connection-choice";s.page in setOf("server-update","server-migration")->"server-maintenance";s.page in setOf("server-user-invite","server-user-devices")->"server-user";s.page in setOf("server-user","server-user-create")->"server-users";s.page in setOf("managed-devices","managed-pairing")->"managed-account";s.page.startsWith("settings-")||s.page in setOf("connection-choice","managed-login","managed-account","server-overview","server-install")->"settings";s.page.startsWith("server-")->"server-overview";s.page in setOf("files","preparing") -> "releases";s.page=="releases" -> "detail";s.page=="detail" -> s.originPage;s.page==LibrarySection.Continue.route -> continueOrigin;LibrarySection.fromRoute(s.page)!=null -> "library";else -> "home"}
        showPage(target)
    }
    fun cancel() { generation++; work?.cancel(); update { it.copy(busy=false,loadingMore=false) } }
    @Synchronized private fun repositories(c:Config=state.value.config):Pair<ReleaseRepository,StreamGateway> {
        if(cachedConfig==c) cachedRepositories?.let {return it}
        if(c.demo) return DemoReleases to DemoGateway
        return playbackRepositories(c,secrets,diagnostics).also {cachedConfig=c;cachedRepositories=it}
    }
    private fun metadataRepository(c:Config=state.value.config) =
        MetadataRepository(ManagedMetadata(ManagedApi(c,secrets)),dao,c.scope)
    internal suspend fun playbackArtwork(item: Metadata, config: Config): Metadata = withContext(Dispatchers.IO) {
        metadataRepository(config).titleFacts(item.id, withArtwork = true) ?: item
    }
    internal suspend fun cast(id: String, config: Config): List<CastMember> =
        withContext(Dispatchers.IO) { metadataRepository(config).cast(id) }

    internal suspend fun actorFilmography(id: Long, config: Config): List<Metadata> =
        withContext(Dispatchers.IO) { metadataRepository(config).actorFilmography(id) }

    suspend fun loadTitleFacts(item: Metadata, config: Config) {
        if (!config.historyEnabled ||
            !item.id.matches(Regex("tmdb:(movie|tv):[0-9]+"))
        ) return
        val detail = try {
            withContext(Dispatchers.IO) {
                val repository = metadataRepository(config)
                repository.titleFacts(item.id, withArtwork = true)
                    ?: if (item.overview.isNullOrBlank() || item.poster == null && item.backdrop == null) {
                        repository.titleFacts(item.id)
                    } else null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return
        update { current ->
            val selected = current.selectedMetadata
            if (current.config != config || selected?.id != item.id || current.page != "detail") current
            else current.copy(selectedMetadata = selected.copy(
                poster = detail.poster ?: selected.poster, backdrop = detail.backdrop ?: selected.backdrop,
                overview = detail.overview?.takeIf(String::isNotBlank) ?: selected.overview, year = detail.year ?: selected.year,
                genre = detail.genre ?: selected.genre, runtimeMinutes = detail.runtimeMinutes ?: selected.runtimeMinutes,
                logo = detail.logo ?: selected.logo, originalTitle = detail.originalTitle ?: selected.originalTitle,
                tmdbRating = detail.tmdbRating ?: selected.tmdbRating,
                seasonPosters = detail.seasonPosters.ifEmpty { selected.seasonPosters },
                animation = detail.animation || selected.animation,
                originalLanguage = detail.originalLanguage ?: selected.originalLanguage,
            ))
        }
    }
    fun catalogSection(section:CatalogSection) {
        if(state.value.catalogSection==section)return
        update {it.copy(catalogSection=section,catalog=emptyList(),focusKey="")}
        refreshCatalog()
    }
    fun refreshCatalog(force:Boolean=false) {
        catalogJob?.cancel()
        if(!state.value.config.historyEnabled) {update {it.copy(catalog=emptyList(),catalogBusy=false,catalogMessage="")};return}
        update {it.copy(catalogBusy=true,catalogMessage="")}
        catalogJob=viewModelScope.launch {try {
            val result=withContext(Dispatchers.IO) {metadataRepository().home(force,state.value.catalogSection)}
            update {it.copy(catalog=result.items,catalogBusy=false,catalogMessage="")}
        } catch(e:CancellationException) {throw e} catch(e:Exception) {
            diagnostics.failure(Diagnostics.Event.CATALOG,e)
            update {it.copy(catalogBusy=false,catalogMessage=safeError(e)+appText(R.string.watch_release_search_and_playback_work_independently))}
        }}
    }
    private var titleReleaseSearch:TitleReleaseSearch?=null

    private fun releasePage(repository: ReleaseRepository, publish: (suspend (List<Release>) -> Unit)? = null):
        suspend (String, Int, String?) -> SearchResult {
        val partial = linkedMapOf<Triple<String, Int, String?>, List<Release>>()
        val lock = Mutex()
        return { query, page, cursor ->
            if (repository is ManagedReleases) {
                val key = Triple(query, page, cursor)
                val update: (suspend (List<Release>) -> Unit)? = publish?.let { display ->
                    { rows -> lock.withLock {
                        partial[key] = rows
                        display(partial.values.flatten())
                    } }
                }
                repository.searchPage(query, page, cursor = cursor, onProgress = update).also { result ->
                    if (result.releases.isNotEmpty()) update?.invoke(result.releases)
                }
            } else if (page == 0) repository.search(query) else SearchResult(emptyList())
        }
    }

    private fun releaseOrder(query: String, item: Metadata?, mode: ReleaseSearchMode): (List<Release>) -> List<Release> {
        if (mode == ReleaseSearchMode.Raw) return { it.distinctBy(Release::id) }
        val strict = mode == ReleaseSearchMode.Strict
        return when (item?.kind) {
            "movie" -> MovieReleaseMatcher(item, strict)::rank
            "tv" -> SeriesReleaseMatcher(item, strict)::rank
            else -> { rows -> rankReleaseQuery(query, mode, rows).distinctBy { it.hash ?: it.id } }
        }
    }

    fun search(query:String) = search(query,releasesOnly=false)
    private fun search(query:String,releasesOnly:Boolean,item:Metadata?=null) {
        if(!releasesOnly) tvSearchOrigin=null
        val term=query.trim()
        val config=state.value.config
        val activeQuery=term.length>=2||(releasesOnly||config.releaseSearchMode==ReleaseSearchMode.Raw)&&term.isNotEmpty()
        cancel(); pageIndex=0; titleReleaseSearch=null; val token=generation
        update { it.copy(selectedMetadata=it.selectedMetadata?.takeIf {m->m.title==term},metadata=emptyList(),results=emptyList(),more=false,nextReleaseCursor=null,episodeTargetId=null,episodeDownload=false,releaseSeason=null,releaseEpisode=null,query=query,focusKey=if(isTv&&!releasesOnly) "" else it.focusKey,page=if(releasesOnly) "releases" else "search",busy=activeQuery,message="",failures=emptyList()) }
        if(!activeQuery) return
        work=viewModelScope.launch {
            if(!releasesOnly) delay(400)
            supervisorScope {
                if(!releasesOnly&&config.historyEnabled) launch {
                    try {val result=withContext(Dispatchers.IO) {metadataRepository(config).search(term)};if(token==generation) update {it.copy(metadata=result.items,metadataCached=result.cached)}}
                    catch(e:CancellationException) {throw e} catch(_:Exception) {if(token==generation) update {it.copy(metadata=emptyList())}}
                }
                try {
                    val repository=repositories(config).first
                    val order=releaseOrder(query,item,config.releaseSearchMode)
                    val fetch=releasePage(repository) { rows ->
                        val ranked=order(rows)
                        withContext(Dispatchers.Main.immediate) {
                            if(token==generation) update {it.copy(results=ranked)}
                        }
                    }
                    val contextual=item?.takeUnless {config.demo}?.let {
                        withContext(Dispatchers.IO) {TitleReleaseSearch.start(it,config.releaseSearchMode,fetch=fetch)}
                    }
                    val result=contextual?.result ?: withContext(Dispatchers.IO) {
                        val first=fetch(if(config.releaseSearchMode==ReleaseSearchMode.Raw) query else term,0,null)
                        if(config.demo) first else first.copy(releases=rankReleaseQuery(query,config.releaseSearchMode,first.releases))
                    }
                    if(token==generation) {
                        titleReleaseSearch=contextual
                        update {it.copy(results=result.releases.ifEmpty {if(result.failures.isEmpty()) emptyList() else it.results},
                            more=result.more,nextReleaseCursor=result.nextCursor,failures=result.failures,message=when {
                            result.releases.isNotEmpty() -> ""
                            result.failures.isNotEmpty() -> appText(R.string.watch_could_not_search)
                            contextual!=null && item.kind=="movie" -> appText(R.string.watch_no_releases_found_for_this_movie)
                            contextual!=null -> appText(R.string.watch_no_releases_found)
                            else -> appText(R.string.watch_no_results_change_your_search_query)
                        })}
                    }
                } catch(e:CancellationException) {throw e} catch(e:Exception) {if(token==generation) update {it.copy(message=safeError(e))}}
            }
            if(token==generation) update {it.copy(busy=false)}
        }
    }

    fun loadMore(retryFailed:Boolean=false) {
        val previous=state.value
        val contextual=titleReleaseSearch.takeIf {previous.page=="releases"}
        if(previous.busy || previous.loadingMore || (!retryFailed && !previous.more)) return
        cancel();val token=generation;update {it.copy(loadingMore=true)}
        work=viewModelScope.launch {
            try {
                if(contextual!=null) {
                    val next=withContext(Dispatchers.IO) {contextual.loadMore(releasePage(repositories(previous.config).first))}
                    if(token==generation) {
                        titleReleaseSearch=next
                        update {it.copy(results=next.result.releases,more=next.result.more,nextReleaseCursor=next.result.nextCursor,
                            failures=next.result.failures,loadingMore=false)}
                    }
                    return@launch
                }
                val page=if(retryFailed) pageIndex else pageIndex+1
                val result=withContext(Dispatchers.IO) {
                    val repository=repositories(previous.config).first as? ManagedReleases ?: return@withContext null
                    val query=if(previous.config.releaseSearchMode==ReleaseSearchMode.Raw) previous.query else previous.query.trim()
                    val next=repository.searchPage(query,if(retryFailed && previous.nextReleaseCursor==null) 0 else page, cursor=previous.nextReleaseCursor)
                    if(previous.nextReleaseCursor!=null && next.releases.isEmpty() && next.failures.isNotEmpty()) {
                        next.copy(releases=previous.results,more=previous.more,nextCursor=previous.nextReleaseCursor)
                    } else next.copy(releases=rankReleaseQuery(query,previous.config.releaseSearchMode,
                        (previous.results+next.releases).distinctBy {
                            if(previous.config.releaseSearchMode==ReleaseSearchMode.Raw) it.id else it.hash ?: it.id
                        }))
                }
                if(token==generation) {
                    if(result!=null&&!retryFailed) pageIndex=page
                    update {if(result==null) it.copy(loadingMore=false) else it.copy(results=result.releases,more=result.more,nextReleaseCursor=result.nextCursor,failures=result.failures,loadingMore=false)}
                }
            } catch(e:CancellationException) {throw e} catch(e:Exception) {if(token==generation) update {it.copy(loadingMore=false,failures=listOf(safeError(e)))}}
        }
    }
    fun retryReleaseSearch() {
        val current=state.value
        if(current.page=="releases") {
            if(current.selectedMetadata?.kind=="movie" && titleReleaseSearch?.result?.more==true && current.failures.isNotEmpty()) loadMore()
            else if(current.releaseSeason!=null && current.selectedMetadata!=null) findSeriesReleases(current.selectedMetadata,current.releaseSeason,
                current.releaseEpisode,current.episodeTargetId,current.episodeDownload)
            else if(current.episodeDownload) findMovieDownloadReleases()
            else if(current.selectedMetadata?.kind in setOf("movie","tv")) findReleases()
            else search(current.query,releasesOnly=true)
        } else search(current.query)
    }
    fun metadata(item:Metadata,focusKey:String=item.id,cache:Boolean=true,record:Boolean=true) {
        rememberTvSearch(focusKey)
        sourcePosition=null
        detailOrigin=null
        cancel();update {it.copy(selectedMetadata=item,selected=null,episodeTargetId=null,episodeDownload=false,remotePlayback=false,downloadSelection=false,resumePath=null,releaseSeason=null,releaseEpisode=null,page="detail",originPage=if(it.page in setOf("home","search","library","history")||LibrarySection.fromRoute(it.page)!=null) it.page else it.originPage,focusKey=focusKey,handle=null)}
        val c=state.value.config
        if (record) viewModelScope.launch(Dispatchers.IO) {if(c.historyEnabled){if(cache)dao.cacheTitle("${c.scope}:${item.id}",item,System.currentTimeMillis());managed.record(c,"opening",item.id,LibraryEntry(item.id,item.title,"TMDB",System.currentTimeMillis(),metadataId=item.id).syncJson())}}
    }
    private data class DetailOrigin(val release:Release?, val focusKey:String)
    private var detailOrigin:DetailOrigin?=null
    private data class DetailSourceKey(val config:Config,val id:String,val title:String,val year:Int?,val originalTitle:String?)
    private var detailSourceKey:DetailSourceKey?=null
    private var detailSourceResult:SearchResult?=null
    private var detailReleaseSearch:TitleReleaseSearch?=null

    /** Look up sources for the detail tab without replacing the user's search results. */
    suspend fun titleReleases(item:Metadata,refresh:Boolean=false,loadMore:Boolean=false,
        publish:(suspend (List<Release>)->Unit)?=null):SearchResult {
        val config=state.value.config
        val key=DetailSourceKey(config,item.id,item.title,item.year,item.originalTitle)
        val previous=detailSourceResult.takeIf {detailSourceKey==key}
        if(!refresh && !loadMore && previous!=null &&
            (previous.releases.isNotEmpty() || previous.failures.isEmpty() || previous.more)) return previous
        val repository=repositories(config).first
        val order=releaseOrder(item.title,item,config.releaseSearchMode)
        val fetch=releasePage(repository,publish?.takeUnless {loadMore}?.let {display ->
            { rows ->
                val ranked=order(rows)
                withContext(Dispatchers.Main.immediate) {display(ranked)}
            }
        })
        if(item.kind in setOf("movie","tv") && !config.demo) {
            val current=detailReleaseSearch.takeIf {detailSourceKey==key}
            val next=withContext(Dispatchers.IO) {
                if(loadMore && current!=null) current.loadMore(fetch) else TitleReleaseSearch.start(item,config.releaseSearchMode,fetch=fetch)
            }
            detailSourceKey=key
            detailReleaseSearch=next
            detailSourceResult=next.result
            return next.result
        }
        return withContext(Dispatchers.IO) {
            if(!loadMore) fetch(item.title,0,null)
            else if(previous?.nextCursor!=null && repository is ManagedReleases) {
                val next=repository.searchPage(item.title,page=1,cursor=previous.nextCursor)
                if(next.releases.isEmpty() && next.failures.isNotEmpty()) previous.copy(failures=next.failures)
                else next.copy(releases=(previous.releases+next.releases).distinctBy {it.hash ?: it.id})
            } else previous ?: SearchResult(emptyList())
        }.also {result ->
            if (result.releases.isNotEmpty() || result.failures.isEmpty()) {
                detailSourceKey=key
                detailReleaseSearch=null
                detailSourceResult=result
            }
        }
    }
    fun findReleases() {
        val item=state.value.selectedMetadata ?: return
        search(item.title,releasesOnly=true,item=item.takeIf {it.kind in setOf("movie","tv")})
    }
    fun findSeriesReleases(item:Metadata,season:Int,episode:Int?,targetId:String?=null,download:Boolean=false) {
        search(item.title,releasesOnly=true,item=item)
        update {it.copy(selectedMetadata=item,releaseSeason=season,releaseEpisode=episode,episodeTargetId=targetId,episodeDownload=download,resumePath=null)}
    }

    // The advertised size only guides the alternative. Preparation verifies the actual media file.
    internal fun smallerMovieRelease(selected: Release, free: Long): Release? {
        val choices = if (isAutomaticPreparation) movieCandidates else state.value.results
        return choices.filter { it.id != selected.id && (it.size ?: 0L) in 1L..free &&
            it.resolution != "Не указано" && it.resolution != selected.resolution }
            .maxByOrNull { it.size ?: 0 }
    }

    private var movieCandidates: List<Release> = emptyList()

    internal fun chooseSeasonEpisodes() {
        update { it.copy(chooseEpisodes = true) }
    }

    internal fun chooseMovieDownload(release: Release) {
        if (isAutomaticPreparation) {
            playerClosed()
            update { it.copy(page = "releases", episodeDownload = true, results = movieCandidates, query = it.selectedMetadata?.title.orEmpty()) }
        }
        playRelease(release, null, download = true)
    }

    internal fun findMovieDownloadReleases() {
        val item = state.value.selectedMetadata ?: return
        if (detailOrigin != null) playerClosed()
        search(item.title, releasesOnly = true, item = item)
        update { it.copy(episodeDownload = true) }
    }

    fun open(release:Release,focusKey:String=release.id,metadata:Metadata?=state.value.selectedMetadata?.takeIf {state.value.page in setOf("releases","search","detail")},record:Boolean=true) {
        rememberTvSearch(focusKey)
        cancel(); update { it.copy(selectedMetadata=metadata,selected=release,episodeTargetId=null,episodeDownload=false,remotePlayback=false,downloadSelection=false,resumePath=null,page="detail",originPage=if(it.page in listOf("search","home","library","history")||LibrarySection.fromRoute(it.page)!=null) it.page else it.originPage,focusKey=if(it.page=="releases"&&metadata!=null) it.focusKey else focusKey,handle=null,message="") }
        if (record) recordOpening(state.value.config,release,metadata)
    }
    private fun recordOpening(c:Config,release:Release,metadata:Metadata?) {
        viewModelScope.launch(Dispatchers.IO) {if(c.historyEnabled) {
            secrets.put("release:${c.scope}:${release.id}",release.json())
            managed.record(c,"opening",release.id,LibraryEntry(release.id,release.title,release.source,System.currentTimeMillis(),metadataId=metadata?.id).syncJson())
        }}
    }
    fun restore(entry:LibraryEntry, progress:Progress?=null) {
        if(state.value.busy) return
        cancel();val c=state.value.config;val token=generation
        update {it.copy(busy=true,message="")}
        work=viewModelScope.launch {
            try {
                val metadata=entry.metadataId?.let {id->withContext(Dispatchers.IO) {
                    dao.metadata("${c.scope.ifBlank { c.profileKey }}:$id")?.let {metadataFromJson(it.json)}
                        ?: Metadata(id,entry.title,null,null,kind=if(id.startsWith("tmdb:tv:"))"tv" else "movie")
                }}
                val release=if(metadata!=null) null else withContext(Dispatchers.IO) {
                    val raw=secrets.get("release:${c.scope}:${entry.id}")
                    raw.takeIf {it.isNotBlank()}?.let(::releaseFromJson) ?: progress?.resumeRelease(entry.title,entry.source)
                }
                if(state.value.config.profileKey!=c.profileKey||generation!=token) return@launch
                when {
                    metadata!=null -> this@WatchModel.metadata(metadata,cache=false)
                    release!=null -> open(release,metadata=null)
                    else -> {search(entry.title);update {it.copy(message=appText(R.string.watch_the_saved_link_is_unavailable_search_for))}}
                }
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {if(generation==token) update {it.copy(busy=false,message=safeError(e))}}
        }
    }
    fun resume(saved:Progress,onTv:Boolean=false,nextEpisode:Boolean=false) {
        detailOrigin=null
        val anime = saved.animeSeason()
        if (anime != null) {
            val current = state.value
            if (current.busy || !current.config.historyEnabled) return
            val title = current.selectedMetadata?.takeIf { it.id == anime.metadataId }
                ?: Metadata(anime.metadataId, library.value.firstOrNull { it.id == saved.releaseId }?.title ?: "Animetka",
                    null, null, if (anime.movie) "movie" else "tv", animation = anime.movie, originalLanguage = "ja".takeIf { anime.movie })
            val endOfSeason = nextEpisode && title.seasonPosters.any {
                it.number == anime.season && it.episodeCount == saved.fileId
            } && title.seasonPosters.any { it.number == anime.season + 1 }
            startAnime(title, if (endOfSeason) anime.season + 1 else anime.season,
                if (endOfSeason) 1 else saved.fileId + if (nextEpisode) 1 else 0, onTv, true)
            return
        }
        if(onTv&&(!remote.value.canLaunch||remote.value.profileKey!=state.value.config.profileKey))return
        android.util.Log.d("MJWatch","Resume requested")
        if(state.value.busy) return
        cancel();val token=generation;val route=remote.value.target?.let {it.id+":"+it.instance};val c=state.value.config;val context=state.value.selectedMetadata;val focus=state.value.focusKey
        update {it.copy(busy=true,remotePlayback=onTv,message="")}
        work=viewModelScope.launch {
            try {
                val recovered=saved.resumeRelease(context?.title ?: state.value.selected?.title ?: saved.releaseId,appText(R.string.watch_watch_history))
                val local=withContext(Dispatchers.IO) {
                    val raw=secrets.get("release:${c.scope}:${saved.releaseId}")
                    raw.takeIf {it.isNotBlank()}?.let {runCatching {releaseFromJson(it)}.getOrNull()}
                        ?.takeIf {!it.magnet.isNullOrBlank()||!it.download.isNullOrBlank()}
                }
                val release=local ?: recovered
                checkNotNull(release) {appText(R.string.watch_the_saved_release_is_unavailable_choose_another)}
                if(token==generation) {
                    if(canStartPlayback&&(!onTv||isTv||route==remote.value.target?.let {it.id+":"+it.instance})) {
                        open(release,focusKey=focus,metadata=context);update {it.copy(resumePath=saved.path,resumeNext=nextEpisode,remotePlayback=onTv)}
                        prepare(recovered?.takeIf {local?.magnet.isNullOrBlank()&&local!=null})
                    } else update {it.copy(busy=false,message=appText(R.string.watch_the_target_changed_start_playback_on_the))}
                }
            } catch(e:CancellationException) {throw e} catch(e:Exception) {if(token==generation) update {it.copy(busy=false,message=safeError(e))}}
        }
    }
    internal fun clearAutomaticFileRequest(message:String) {
        update {it.copy(resumePath=null,resumeNext=false,automaticFileId=null,message=message)}
    }
    fun isFileSelectionActive(hash:String?,releaseId:String?):Boolean {
        val s=state.value;val ok=canStartPlayback&&s.page=="files"&&s.handle?.hash==hash&&s.selected?.id==releaseId
        if(!ok) android.util.Log.d("MJWatch","Ignored stale playback launch: page=${s.page}, sameHandle=${s.handle?.hash==hash}, sameRelease=${s.selected?.id==releaseId}")
        return ok
    }
    fun bookmark() {
        val m=state.value.selectedMetadata;val r=state.value.selected
        val entry=if(m!=null) LibraryEntry(m.id,m.title,"TMDB",metadataId=m.id) else r?.let {LibraryEntry(it.id,it.title,it.source)} ?: return
        val c=state.value.config
        viewModelScope.launch(Dispatchers.IO) {if(c.historyEnabled) {val old=scopedLibrary.value.takeIf{it.context==c.profileKey}?.entries?.firstOrNull {it.id==entry.id};managed.record(c,"favorite",entry.id,entry.copy(bookmarked=old?.bookmarked!=true).syncJson())} else if(c.demo) {m?.let {dao.put(CachedMetadata("demo:${it.id}",it.json(),System.currentTimeMillis()))};r?.let {secrets.put("release::${it.id}",it.json())};dao.toggleBookmark(entry)}}
    }
    suspend fun playbackPosition(config:Config,releaseId:String,key:String):Long =
        if(config.historyEnabled) db.syncDao().resumeProgress(config.scope,releaseId,key)?.takeUnless {it.completed}?.positionMs ?: 0
        else 0

    fun remove(entries:List<LibraryEntry>,bookmarkOnly:Boolean=false) {
        val c=state.value.config
        val removed=entries.filter {!bookmarkOnly||it.bookmarked}
        viewModelScope.launch(Dispatchers.IO) {
            if(state.value.config.profileKey!=c.profileKey)return@launch
            try {
                val history=if(c.historyEnabled&&!bookmarkOnly) {
                    SyncEngine(ManagedApi(c,secrets),db.syncDao()).removeHistory(removed.mapTo(mutableSetOf()) {it.id})
                } else {
                    for(entry in removed) {
                        if(c.historyEnabled) managed.record(c,"favorite",entry.id,entry.syncJson(),"delete")
                        else if(bookmarkOnly) dao.put((dao.entry(entry.id) ?: entry).copy(bookmarked=false))
                        else if(entry.bookmarked) dao.put(entry.copy(openedAt=0)) else dao.delete(entry.id)
                    }
                    emptyList()
                }
                if(state.value.config.profileKey==c.profileKey&&(!c.historyEnabled||bookmarkOnly||history.isNotEmpty())) {
                    update {it.copy(removed=LibraryRemoval(c.profileKey,removed,bookmarkOnly,history))}
                }
            } catch(e:CancellationException) {
                throw e
            } catch(e:Exception) {
                if(state.value.config.profileKey==c.profileKey)update {it.copy(message=safeError(e))}
            }
        }
    }
    fun undo(removal:LibraryRemoval) {
        val c=state.value.config
        update {it.copy(removed=null)}
        viewModelScope.launch(Dispatchers.IO) {
            if(c.profileKey!=removal.profileKey||state.value.config.profileKey!=c.profileKey)return@launch
            try {
                if(c.historyEnabled&&!removal.bookmarks) {
                    SyncEngine(ManagedApi(c,secrets),db.syncDao()).restoreHistory(removal.history)
                } else {
                    for(entry in removal.entries) if(c.historyEnabled) {
                        managed.record(c,"favorite",entry.id,entry.syncJson(),"restore")
                    } else dao.put(entry)
                }
            } catch(e:CancellationException) {
                throw e
            } catch(e:Exception) {
                if(state.value.config.profileKey==c.profileKey)update {it.copy(message=safeError(e))}
            }
        }
    }
    fun clearUndo() {update {it.copy(removed=null)}}
    fun playRelease(release:Release,season:Int?,onTv:Boolean=false,download:Boolean=false,fromDetailTab:Boolean=false,chooseEpisodes:Boolean=false) {
        if(onTv&&(!remote.value.canLaunch||remote.value.profileKey!=state.value.config.profileKey))return
        val selection=state.value
        val origin=if(fromDetailTab) DetailOrigin(selection.selected,selection.focusKey) else null
        val targetSeason = selection.releaseSeason.takeIf { download && selection.episodeDownload } ?: season
        val episode=selection.releaseEpisode.takeIf { targetSeason==selection.releaseSeason }
        if(selection.selected?.id!=release.id)open(release)
        else if(selection.page=="releases"&&selection.busy) cancel()
        detailOrigin=origin
        update {it.copy(remotePlayback=onTv,downloadSelection=download,releaseSeason=targetSeason,releaseEpisode=episode,
            episodeDownload = download && selection.episodeDownload, chooseEpisodes = chooseEpisodes)}
        prepare()
    }
    fun prepare() = prepare(null)

    private data class AutomaticPlayback(
        val config: Config, val title: Metadata?, val release: Release?, val season: Int?, val episode: Int?,
        val tv: Pair<String, String>?, val download: Boolean = false, val animeOnly: Boolean = false,
        val downloadSource: AnimeSource? = null, val pickEpisodes: Boolean = false,
    )
    private var automaticPlayback: AutomaticPlayback? = null
    internal val isAutomaticPreparation get() = automaticPlayback != null

    private data class AnimeLookup(val config: Config, val route: String)
    private val animeCache = object : LinkedHashMap<AnimeLookup, Pair<Long, List<AnimeSource>?>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<AnimeLookup, Pair<Long, List<AnimeSource>?>>?) = size > 24
    }

    private val animeLookups = mutableMapOf<AnimeLookup, Deferred<List<AnimeSource>?>>()

    internal suspend fun animeSource(item: Metadata, season: Int = 1, episode: Int = 1): AnimeSource? {
        val c = state.value.config
        if (!c.historyEnabled || !item.canCheckAnimetka() || season !in 1..99 ||
            episode !in 1..9999 || !item.id.matches(Regex("tmdb:(tv|movie):[1-9][0-9]{0,9}"))) return null
        val title = AnimeSeason(item.id, season)
        if (title.movie && (season != 1 || episode != 1)) return null
        return animeLookup(c, title.route(episode)) { listOf(animeSource(title, episode)) }?.singleOrNull()
    }

    internal suspend fun animeSeasons(item: Metadata, resumes: Map<Int, Progress>): List<AnimeSource>? {
        val c = state.value.config
        if (!c.historyEnabled || !item.canCheckAnimetka() || item.kind != "tv" ||
            !item.id.matches(Regex("tmdb:tv:[1-9][0-9]{0,9}"))) return null
        val route = animeSeasonsRoute(item.id, resumes)
        return animeLookup(c, route, item.id) { authorized(route).animeSeasonSources() }
    }

    private suspend fun animeLookup(
        c: Config, route: String, titleId: String? = null, load: suspend ManagedApi.() -> List<AnimeSource>,
    ): List<AnimeSource>? {
        val key = AnimeLookup(c, route)
        // A tap removes the details composable. Keep its in-flight lookup alive
        // for quick play, coalescing the menu, tab and hero requests.
        val lookup = synchronized(animeCache) {
            animeCache[key]?.let { (expires, source) -> if (expires > android.os.SystemClock.elapsedRealtime()) return source }
            animeLookups.getOrPut(key) {
                viewModelScope.async(Dispatchers.IO) {
                    val result = try {
                        ManagedApi(c, secrets).load()
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    synchronized(animeCache) {
                        animeLookups.remove(key)
                        val ttl = if (result.isNullOrEmpty()) 5_000L else 120_000L
                        val expires = android.os.SystemClock.elapsedRealtime() + ttl
                        if (titleId != null) result?.forEach { row ->
                            val episodeKey = AnimeLookup(c, AnimeSeason(titleId, row.season).route(row.episode))
                            animeCache[episodeKey] = expires to listOf(row)
                        }
                        animeCache[key] = expires to result
                    }
                    result
                }
            }
        }
        return lookup.await()
    }

    internal fun playAnime(item: Metadata, source: AnimeSource, onTv: Boolean = false, fromDetailTab: Boolean = false,
        resume: Progress? = null) {
        val season = AnimeSeason(item.id, source.season)
        if (fromDetailTab && !season.movie) {
            sourcePosition = resume?.takeIf { it.canResume && episodeNumber(it.path) == EpisodeNumber(source.season, source.episode) }
                ?.let { SourcePosition(state.value.config.profileKey, season, source.episode, it.positionMs) }
        }
        startAnime(item, source.season, source.episode, onTv, fromDetailTab)
    }

    private fun startAnime(item: Metadata, season: Int, episode: Int, onTv: Boolean, fromDetailTab: Boolean) {
        val current = state.value
        if (!current.config.historyEnabled) return
        val target = if (onTv) remote.value.takeIf { it.canLaunch && it.profileKey == current.config.profileKey }
            ?.target?.let { it.id to it.instance } ?: return else null
        detailOrigin = DetailOrigin(current.selected.takeIf { fromDetailTab }, current.focusKey)
        startAutomaticPlayback(AutomaticPlayback(current.config, item, null, season, episode, target, animeOnly = true))
    }

    internal val animePreparation get() = automaticPlayback?.animeOnly == true

    private data class SourcePosition(val profile: String, val season: AnimeSeason, val episode: Int, val position: Long)
    private var sourcePosition: SourcePosition? = null

    internal fun alternatePosition(file: TorrentFile, season: Int?): Long? {
        val saved = sourcePosition ?: return null
        val s = state.value
        val number = episodeNumber(file.path)
        if (s.config.profileKey != saved.profile || s.selectedMetadata?.id != saved.season.metadataId) return null
        if (!saved.season.movie && (number.episode != saved.episode || (number.season ?: season) != saved.season.season)) return null
        return saved.position.takeIf { it > 0 }
    }

    internal fun tvAnimeSources(request: dev.mjwatch.playback.RemoteReceiver.SourceRequest) {
        val series = AnimeSeason.parse(request.releaseId) ?: return
        val item = Metadata(series.metadataId, request.title, null, null, if (series.movie) "movie" else "tv",
            animation = series.movie, originalLanguage = "ja".takeIf { series.movie })
        metadata(item, cache = false, record = false)
        update { it.copy(releaseSeason = series.season) }
        otherAnimeSources(request.episode, request.position)
    }

    internal fun otherAnimeSources(fileId: Int = 0, position: Long = 0) {
        val current = state.value
        val title = current.selectedMetadata ?: return
        val season = current.releaseSeason ?: 1
        val episode = fileId.takeIf { it > 0 } ?: current.releaseEpisode ?: 1
        playerClosed()
        sourcePosition = SourcePosition(current.config.profileKey, AnimeSeason(title.id, season), episode, position)
        if (title.kind == "tv") findSeriesReleases(title, season, episode) else findReleases()
    }

    private suspend fun prepareAnime(request: AutomaticPlayback, item: Metadata): TorrentHandle? {
        if (request.tv != null && remote.value.target?.video?.supportsAnime != true) return null
        val season = AnimeSeason(item.id, request.season ?: 1)
        val episode = request.downloadSource?.episode ?: request.episode ?: 1
        if (!request.animeOnly && animeSource(item, season.season, episode) == null) return null
        return try {
            withContext(Dispatchers.IO) {
                ManagedApi(request.config, secrets).authorized(season.route(episode), "POST")
                    .animeHandle(season.releaseId).also { handle -> require(handle.files.any { it.serverFileId == episode }) }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    internal fun watchAutomatically(
        title: Metadata?, release: Release? = null, season: Int? = null, episode: Int? = null, onTv: Boolean = false,
    ) {
        val current = state.value
        if (current.busy || title == null && release == null) return
        val target = if (onTv) remote.value.takeIf { it.canLaunch && it.profileKey == current.config.profileKey }
            ?.target?.let { it.id to it.instance } ?: return else null
        detailOrigin = DetailOrigin(current.selected, current.focusKey)
        startAutomaticPlayback(AutomaticPlayback(current.config, title, release, season, episode, target))
    }

    internal fun downloadMovie(title: Metadata?, release: Release?) {
        val current = state.value
        if (current.busy || current.config.demo || title == null && release == null) return
        if (title?.canCheckAnimetka() == true && title.kind == "movie") {
            findMovieDownloadReleases()
            return
        }
        detailOrigin = DetailOrigin(current.selected, current.focusKey)
        startAutomaticPlayback(AutomaticPlayback(current.config, title, release, null, null, null, download = true))
    }

    internal fun downloadAnime(title: Metadata, source: AnimeSource, pickEpisodes: Boolean = false) {
        val current = state.value
        if (isTv || !current.config.historyEnabled || !title.canCheckAnimetka()) return
        val season = source.season.takeIf { title.kind == "tv" }
        val episode = current.releaseEpisode?.takeIf { current.releaseSeason == season }
        if (episode != null && source.episode != episode) return
        detailOrigin = DetailOrigin(current.selected, current.focusKey)
        startAutomaticPlayback(AutomaticPlayback(current.config, title, null, season, episode, null,
            download = true, animeOnly = true, downloadSource = source, pickEpisodes = pickEpisodes))
    }

    internal fun changeDownloadSource() {
        val current = state.value
        val title = current.selectedMetadata ?: return back()
        val number = current.releaseSeason ?: return findMovieDownloadReleases()
        playerClosed()
        findSeriesReleases(title, number, current.releaseEpisode, download = true)
    }

    internal suspend fun downloadOptions(config: Config, handle: String, file: Int, tid: Int) =
        withContext(Dispatchers.IO) {
            ManagedApi(config, secrets).animeOptions(handle, file, tid, preferred = tid == 0)
        }

    internal fun retryPreparation() {
        val retry = automaticPlayback.takeIf { detailOrigin != null && it?.config == state.value.config }
        if (retry != null) startAutomaticPlayback(retry) else prepare()
    }

    private fun startAutomaticPlayback(request: AutomaticPlayback) {
        cancel()
        automaticPlayback = request
        val token = generation
        val config = request.config
        val target = request.tv
        val title = request.title
        val search = title != null && !config.demo && !request.animeOnly
        update { it.copy(page = "preparing", busy = true, message = "", handle = null, automaticFileId = null,
            selectedMetadata = title, releaseSeason = request.season, releaseEpisode = request.episode,
            resumePath = null, resumeNext = false, remotePlayback = target != null, downloadSelection = request.download,
            episodeDownload = request.download, chooseEpisodes = request.pickEpisodes,
            preparation = if (search) PlaybackPreparation.Finding else PlaybackPreparation.Connecting) }
        work = viewModelScope.launch {
            try {
                val (repository, gateway) = repositories(config)
                val anime = title?.takeIf { (!request.download || request.downloadSource != null) && !config.demo &&
                    (request.animeOnly || it.canCheckAnimetka()) }?.let {
                    async { prepareAnime(request, it) }
                }
                val torrents = async {
                    if (search) withTimeout(90_000) {
                        withContext(Dispatchers.IO) {
                            val fetch = releasePage(repository)
                            val mode = if (config.releaseSearchMode == ReleaseSearchMode.Strict) ReleaseSearchMode.Strict
                                else ReleaseSearchMode.Balanced
                            var pages = TitleReleaseSearch.start(title, mode, includeBroadMovieSearch = true, fetch = fetch)
                            while (pages.result.more) pages = pages.loadMore(fetch, continueAfterFailure = true)
                            pages.result
                        }
                    } else SearchResult(listOfNotNull(request.release ?: if (config.demo) {
                        DemoReleases.items.getOrNull(if (title?.kind == "tv") 1 else 0)
                    } else null))
                }
                // Optional discovery never holds up an already playable torrent.
                val matched = when {
                    anime == null -> null
                    request.animeOnly -> anime.await()
                    else -> select {
                        anime.onAwait { it }
                        torrents.onAwait { if (it.releases.isEmpty()) anime.await() else null }
                    }
                }
                if (matched != null && title != null) {
                    torrents.cancel()
                    if (generation != token || state.value.config != config) return@launch
                    check(target == null || remote.value.target?.let { it.id to it.instance } == target && canStartPlayback) {
                        appText(R.string.watch_the_target_changed_start_playback_on_the)
                    }
                    val release = Release(requireNotNull(matched.contentHash), title.title, "Animetka")
                    if (!request.download) recordOpening(config, release, title)
                    update { it.copy(page = "files", busy = false, selected = release, handle = matched,
                        preparation = PlaybackPreparation.Connecting, automaticFileId = if (request.download) null else request.episode ?: 1) }
                    return@launch
                }
                anime?.cancel()
                if (request.animeOnly) {
                    if (generation == token) update { it.copy(busy = false, message = appText(R.string.watch_anime_unavailable)) }
                    return@launch
                }
                val result = torrents.await()
                update { it.copy(preparation = PlaybackPreparation.Choosing) }
                val matcher = title?.takeIf { search && it.kind == "movie" }?.let {
                    MovieReleaseMatcher(it, config.releaseSearchMode == ReleaseSearchMode.Strict)
                }
                val quality = playbackPreferences.getString("quality", "Все")
                val candidates = withContext(Dispatchers.Default) {
                    result.releases.filter { release ->
                        ensureActive()
                        val seasons = seasonNumbers(release.title)
                        (config.demo || !release.magnet.isNullOrBlank() || !release.download.isNullOrBlank()) &&
                            matcher?.match(release) != MovieReleaseMatch.Collection &&
                            (request.season == null || seasons.isEmpty() || request.season in seasons)
                    }.sortedWith(compareBy<Release> { matcher?.match(it) }
                        .thenBy { it.seeds == 0 }.thenByDescending { it.resolution == quality })
                }
                check(candidates.isNotEmpty()) { appText(if (result.failures.isEmpty())
                    R.string.watch_auto_no_video else R.string.watch_auto_search_unavailable) }
                if (search) delay(380) // Give the choice transition time to read on fast searches.
                check(state.value.config == config) { appText(R.string.watch_auto_try_again) }
                check(target == null || remote.value.target?.let { it.id to it.instance } == target && canStartPlayback) {
                    appText(R.string.watch_the_target_changed_start_playback_on_the)
                }
                update { it.copy(preparation = PlaybackPreparation.Connecting) }
                withTimeout(60_000) {
                    for (release in candidates) {
                        val handle = try {
                            withTimeoutOrNull(12_000) { withContext(Dispatchers.IO) { prepareHandle(gateway, release) } }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        } ?: continue
                        val selected = release
                        if (request.download) {
                            if (generation != token) return@withTimeout
                            movieCandidates = candidates
                            if (handle.files.none { it.canDownload && !it.sample }) continue
                            if (generation == token && state.value.config == config)
                                update { it.copy(page = "files", busy = false, selected = selected, handle = handle) }
                            return@withTimeout
                        }
                        val file = automaticPlaybackFile(handle.files, release, request.season, request.episode, config.demo)
                        if (file == null) {
                            if (!search && request.episode == null && generation == token && state.value.config == config) {
                                update { it.copy(page = "files", busy = false, selected = release, handle = handle) }
                                return@withTimeout
                            }
                            continue
                        }
                        if (generation != token) return@withTimeout
                        check(state.value.config == config) { appText(R.string.watch_auto_try_again) }
                        check(target == null || remote.value.target?.let { it.id to it.instance } == target && canStartPlayback) {
                            appText(R.string.watch_the_target_changed_start_playback_on_the)
                        }
                        recordOpening(config, release, title)
                        update { it.copy(page = "files", busy = false, selected = selected, handle = handle, automaticFileId = file.serverFileId) }
                        return@withTimeout
                    }
                    error(appText(R.string.watch_auto_no_video))
                }
            } catch (e: TimeoutCancellationException) {
                if (token == generation) update { it.copy(busy = false, message = appText(R.string.watch_auto_try_again)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == generation) update { it.copy(busy = false, message = safeError(e)) }
            }
        }
    }

    private suspend fun prepareHandle(
        gateway: StreamGateway, release: Release, previous: TorrentHandle? = null,
        fallback: Release? = null, acknowledged: (TorrentHandle, Release) -> Unit = { _, _ -> },
    ): TorrentHandle {
        val known = previous?.hash
        var source = release
        var handle = try {
            if (known == null) gateway.add(release) else try {
                gateway.status(known)
            } catch (e: HttpFailure) {
                if (e.status != 404) throw e
                gateway.add(release)
            }
        } catch (e: HttpFailure) {
            if (fallback == null || e.status !in setOf(404, 410)) throw e
            source = fallback
            gateway.add(fallback)
        }
        acknowledged(handle, source)
        var polls = 0
        while (handle.files.isEmpty()) {
            delay(if (polls++ < 10) 1000 else 2000)
            handle = gateway.status(handle.hash)
        }
        return handle
    }

    private fun prepare(fallback:Release?) {
        if(!canStartPlayback)return
        if(state.value.busy) return
        cancel(); val token=generation; val release=state.value.selected ?: return
        automaticPlayback = null
        update { it.copy(page="preparing",busy=true,message="",preparation=PlaybackPreparation.Connecting,automaticFileId=null) }
        work=viewModelScope.launch {
            try { val handle=withContext(Dispatchers.IO) { withTimeout(60_000) {
                val current = state.value
                prepareHandle(repositories(current.config).second, release, current.handle, fallback) { h, source ->
                    // Keep the acknowledged handle for retries after a metadata timeout.
                    if(token==generation) update {it.copy(handle=h, selected=source)}
                }
            } }
                if(token==generation) update { it.copy(handle=handle,page="files",busy=false,message="") }
            } catch(e:CancellationException) {
                if(e !is TimeoutCancellationException || token!=generation) throw e
                diagnostics.failure(Diagnostics.Event.PLAYBACK_PREPARATION,e)
                update { it.copy(busy=false,message=appText(R.string.watch_the_server_did_not_prepare_the_files)) }
            } catch(e:Exception) {
                diagnostics.failure(Diagnostics.Event.PLAYBACK_PREPARATION,e)
                if(token==generation) update { it.copy(busy=false,message=safeError(e)) }
            }
        }
    }
    fun playerClosed() {
        sourcePosition = null
        automaticPlayback = null
        val origin=detailOrigin
        detailOrigin=null
        update {if(origin==null && it.downloadSelection) it.copy(page="detail",selected=if (it.selectedMetadata == null) it.selected else null,
            message="",handle=null,releaseSeason=null,releaseEpisode=null,downloadSelection=false,episodeDownload=false,automaticFileId=null)
        else if(origin==null) it.copy(page="detail",resumePath=null,resumeNext=false,automaticFileId=null) else it.copy(page="detail",selected=origin.release,
            focusKey=origin.focusKey,message="",handle=null,releaseSeason=null,releaseEpisode=null,resumePath=null,
            remotePlayback=false,downloadSelection=false,episodeTargetId=null,episodeDownload=false,automaticFileId=null)}
    }
    internal fun streamGateway(config:Config):StreamGateway = repositories(config).second
    internal fun releaseSpeedProbe(config: Config) = ReleaseSpeedProbe(config, secrets, streamGateway(config))
    fun handleLegacyHistory(delete: Boolean) {
        viewModelScope.launch {
            if (delete) dao.clearLegacyHistory()
            settings.handleLegacyHistory()
            update { it.copy(legacyHistoryRecords = 0) }
        }
    }

    fun startDemo() {
        val current = state.value.config
        if (current.historyEnabled || state.value.busy) return
        if (PlaybackActivity.hasActivePlayback()) {
            update { it.copy(message = appText(R.string.watch_stop_playback_before_changing_the_connection)) }
            return
        }
        viewModelScope.launch {
            update { it.copy(busy = true, message = "") }
            try {
                settings.destination("home")
                settings.save(current.copy(demo = true, serverId = "", userId = ""))
                update { it.copy(page = "home", busy = false) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { update { it.copy(busy = false, message = safeError(e)) } }
        }
    }

    fun saveSearchSettings(draft: Config) {
        val current = state.value.config
        if (state.value.busy || current.profileKey != draft.profileKey) return
        val config = current.withSearchSettings(draft)
        viewModelScope.launch {
            update { it.copy(busy = true, message = "") }
            try {
                settings.save(config, preserveManagedAddress = true)
                if (current != config) {
                    cachedRepositories = null
                    tvSearchOrigin = null
                    titleReleaseSearch = null
                    pageIndex = 0
                    update { it.copy(query = "", results = emptyList(), metadata = emptyList(), more = false,
                        nextReleaseCursor = null, failures = emptyList()) }
                }
                update { it.copy(busy = false) }
                page("settings")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { update { it.copy(busy = false, message = safeError(e)) } }
        }
    }
}

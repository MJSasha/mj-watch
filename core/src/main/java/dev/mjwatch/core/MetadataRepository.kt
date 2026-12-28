package dev.mjwatch.core

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

internal fun tmdbLogo(item:JSONObject,resolve:(String)->String?):String? {
    val logos=item.optJSONObject("images")?.optJSONArray("logos") ?: return null
    val candidates=(0 until logos.length()).mapNotNull {logos.optJSONObject(it)}
    for(language in listOf("ru","en","")) {
        for(logo in candidates) {
            val imageLanguage=if(logo.isNull("iso_639_1")) "" else logo.optString("iso_639_1")
            if(imageLanguage==language) resolve(logo.optString("file_path"))?.let {return it}
        }
    }
    return null
}
internal fun JSONObject.primaryGenre(): String? = optJSONArray("genres")?.optJSONObject(0)
    ?.optString("name")?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
internal fun JSONObject.runtimeMinutes(): Int? = optInt("runtime").takeIf { it > 0 }
internal fun JSONObject.tmdbRating(): Double? = optDouble("vote_average")
    .takeIf { it in 0.0..10.0 && optInt("vote_count") > 0 }

internal fun JSONObject.seasonPosters(resolve: (String) -> String?): List<SeasonPoster> {
    val rows = optJSONArray("seasons") ?: return emptyList()
    return (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val number = row.optInt("season_number", -1).takeIf { it >= 0 } ?: return@mapNotNull null
        val url = resolve(row.optString("poster_path")) ?: return@mapNotNull null
        SeasonPoster(number, row.optInt("episode_count"), url)
    }
}

fun Metadata.seasonPoster(path: String?, seasonHint: Int?): String? {
    if (seasonPosters.isEmpty()) return null
    val season = seasonHint ?: path?.let { episodeNumber(it).season }
    if (season != null) return seasonPosters.firstOrNull { it.number == season }?.url
    if (!animation || originalLanguage != "ja") return null
    val episode = path?.let(::animeEpisodeNumber) ?: return null
    return seasonPosters.firstOrNull { it.number == 1 && episode in 1..it.episodeCount }?.url
}

fun Metadata.json():String=JSONObject().put("id",id).put("title",title).put("poster",poster).put("overview",overview)
    .put("seasons", JSONArray(seasonPosters.map {
        JSONObject().put("season_number", it.number).put("episode_count", it.episodeCount).put("poster_path", it.url)
    }))
    .put("kind",kind).put("year",year).put("backdrop",backdrop).put("animation",animation).put("originalLanguage",originalLanguage).put("genre",genre).put("runtimeMinutes",runtimeMinutes).put("logo",logo).put("originalTitle",originalTitle).put("tmdbRating",tmdbRating ?: JSONObject.NULL).toString()
fun metadataFromJson(raw:String):Metadata {val j=JSONObject(raw)
    fun optional(key:String)=if(j.isNull(key)) null else j.optString(key)
    return Metadata(j.getString("id"),j.getString("title"),optional("poster"),optional("overview"),j.optString("kind","movie"),if(j.isNull("year")) null else j.getInt("year"),optional("backdrop"),j.optBoolean("animation"),optional("originalLanguage"),optional("genre"),j.optInt("runtimeMinutes").takeIf { it > 0 },optional("logo"),optional("originalTitle"),j.optDouble("tmdbRating").takeIf { it in 0.0..10.0 },
        j.seasonPosters { it.takeIf(String::isNotBlank) })
}
data class MetadataResult(val items:List<Metadata>,val cached:Boolean)
class MetadataRepository(private val adapter:MetadataAdapter,private val dao:WatchDao,private val namespace:String="") {
    suspend fun details(id:String,withArtwork:Boolean=false,refreshIncomplete:Boolean=false):Metadata? {
        if(withArtwork) return titleFacts(id,withArtwork=true)
        val key=if(namespace.isBlank())id else "$namespace:$id"
        val cached = dao.metadata(key)
        val stored = cached?.let { metadataFromJson(it.json) }
        if (cached != null && stored != null) {
            if (!refreshIncomplete) return stored
            val fresh = System.currentTimeMillis() - cached.updatedAt < 86_400_000L
            val json = JSONObject(cached.json)
            val ratingChecked = stored.tmdbRating != null || (fresh && json.has("tmdbRating"))
            val artworkChecked = stored.poster != null || (fresh && json.optBoolean("artworkChecked"))
            if (ratingChecked && artworkChecked) return stored
        }
        val detail = adapter.details(id) ?: return stored
        return dao.cacheTitle(key, detail, System.currentTimeMillis(), artworkChecked = true)
    }
    suspend fun titleFacts(id: String, withArtwork:Boolean=false): Metadata? {
        // Catalogue entries and detail responses have different fields. Keep the richer
        // response when refreshing a shelf replaces a catalogue entry.
        val key = if(withArtwork) "$namespace:artwork:$id" else "$namespace:detail:$id"
        val cached = dao.metadata(key)
        if (cached != null && System.currentTimeMillis() - cached.updatedAt < 86_400_000L &&
            !(withArtwork && id.startsWith("tmdb:tv:") && !JSONObject(cached.json).has("seasons"))
        ) return metadataFromJson(cached.json)
        return try {
            (if(withArtwork) adapter.artworkDetails(id) else adapter.details(id))?.let { detail ->
                val rating = detail.tmdbRating ?: cached?.let { metadataFromJson(it.json).tmdbRating }
                detail.copy(tmdbRating=rating).also { dao.put(CachedMetadata(key, it.json(), System.currentTimeMillis())) }
            } ?: cached?.let { metadataFromJson(it.json) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            cached?.let { metadataFromJson(it.json) }
        }
    }
    suspend fun cast(id: String) = adapter.cast(id)
    suspend fun actorFilmography(personId: Long) = adapter.actorFilmography(personId)
    suspend fun search(query:String)=load("${if(namespace.isBlank()) "" else "$namespace:"}search:$query") {adapter.search(query)}
    suspend fun home(force:Boolean=false,section:CatalogSection=CatalogSection.FOR_YOU)=load("${if(namespace.isBlank()) "" else "$namespace:"}home${if(section==CatalogSection.FOR_YOU)"" else ":${section.key}"}",force) {adapter.browse(section)}
    private suspend fun load(query:String,force:Boolean=false,request:suspend ()->List<Metadata>):MetadataResult {
        val row=dao.metadata("query:$query")
        if(!force&&row!=null&&System.currentTimeMillis()-row.updatedAt<86_400_000) {
            val cached=dao.cachedMetadata(query)
            if(cached.size==JSONArray(row.json).length()) return MetadataResult(cached,true)
        }
        return try {val items=request();dao.cacheMetadata(query,items,System.currentTimeMillis(),namespace);MetadataResult(items,false)}
        catch(e:CancellationException) {throw e}
        catch(e:Exception) {val cached=dao.cachedMetadata(query);if(cached.isEmpty()) throw e else MetadataResult(cached,true)}
    }
}

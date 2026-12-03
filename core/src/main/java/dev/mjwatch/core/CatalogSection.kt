package dev.mjwatch.core

enum class CatalogSection(val key:String, private val labelId:Int, private val defaultLabel:String) {
    FOR_YOU("all",R.string.core_for_you,"Для вас"),
    MOVIES("movies",R.string.core_movies,"Фильмы"),
    SERIES("series",R.string.core_series,"Сериалы"),
    ANIME("anime",R.string.core_anime,"Аниме"),
    CARTOONS("cartoons",R.string.core_cartoons,"Мультфильмы");

    val label get()=appTextOr(labelId,defaultLabel)

    fun matches(item:Metadata)=when(this) {
        FOR_YOU->true
        MOVIES->item.kind=="movie"&&!item.animation
        SERIES->item.kind=="tv"&&!item.animation
        ANIME->item.animation&&item.originalLanguage=="ja"
        CARTOONS->item.animation
    }
}

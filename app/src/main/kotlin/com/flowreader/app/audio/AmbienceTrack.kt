package com.flowreader.app.audio

import com.flowreader.app.R

/**
 * The 12 ambience tracks (ARCHITECTURE.md §5.1). All are the SpritePilot set
 * (CC0 1.0 Universal, public domain, commercial use OK, no attribution
 * required), each 13.2 s, seamless-looping. Files live in `res/raw/`.
 *
 * NOT in this list (spec §5.1, A14): `cafe.mp3` and `storm.mp3` exist in the
 * web project's `static/sounds/` but are NOT in the preview's 12-tile grid —
 * do not add them in v1.
 */
enum class AmbienceTrack(
    val id: String,
    val nameZh: String,
    val nameEn: String,
    /** Icon key for the UI layer (FlowIcons): rain / waves / fire / wind / bird / river / droplet / moon / sun / city. */
    val iconKey: String,
    val rawResId: Int,
) {
    RAIN("rain", "雨声", "Rain", "rain", R.raw.rain),
    OCEAN("ocean", "海浪", "Ocean waves", "waves", R.raw.ocean),
    CAMPFIRE("campfire", "篝火", "Campfire", "fire", R.raw.campfire),
    WIND("wind", "风声", "Wind", "wind", R.raw.wind),
    FOREST("forest", "林间鸟鸣", "Forest birds", "bird", R.raw.forest),
    RIVER("river", "溪流", "Stream", "river", R.raw.river),
    CAVE("cave", "洞穴滴水", "Cave drips", "droplet", R.raw.cave),
    NIGHT("night", "夏夜", "Summer night", "moon", R.raw.night),
    DESERT_WIND("desert_wind", "荒漠风声", "Desert wind", "sun", R.raw.desert_wind),
    CITY_NIGHT("city_night", "城市夜晚", "City night", "city", R.raw.city_night),
    DUNGEON("dungeon", "地穴滴水", "Dungeon drips", "droplet", R.raw.dungeon),
    RAIN_ROOF("rain_roof", "屋檐雨声", "Rain on eaves", "roof", R.raw.rain_roof);

    companion object {
        fun fromId(id: String): AmbienceTrack? = entries.firstOrNull { it.id == id }
        val ALL: List<AmbienceTrack> = entries
    }
}

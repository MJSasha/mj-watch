package dev.mjwatch.tv

import dev.mjwatch.core.SeasonSourcesFlow

class SeasonSourcesTest : SeasonSourcesFlow<MainActivity>(MainActivity::class.java, tv = true)

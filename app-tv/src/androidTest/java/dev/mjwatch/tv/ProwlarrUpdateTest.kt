package dev.mjwatch.tv

import dev.mjwatch.core.ProwlarrUpdateFlow

class ProwlarrUpdateTest : ProwlarrUpdateFlow<MainActivity>(MainActivity::class.java, tv = true)

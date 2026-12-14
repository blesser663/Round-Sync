package de.felixnuesse.extract.updates

internal object ForkRelease {
    const val REPOSITORY = "blesser663/Round-Sync"
    private val supported = setOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")

    fun asset(tag: String, flavor: String, abis: List<String>, published: Set<String>): String? {
        if (flavor !in setOf("oss", "rs") || !tag.matches(Regex("v?[0-9]+[.][0-9]+[.][0-9]+"))) return null
        return (abis.filter { it in supported } + "universal")
            .map { "roundsync_$tag-$flavor-$it-release.apk" }
            .firstOrNull { it in published }
    }
}

package io.github.reosam.rex

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder

/** A screen that is open. [place] is what its list's position is kept under while another screen covers it. */
internal class OpenScreen(val screen: Screen, val place: Any)

/** How many screens have been given a place of their own; the next one gets the next number. */
internal class PlacesGiven(var count: Int)

/**
 * The open screens, the last one showing. Each keeps its place (a list's position, and whatever else it holds in
 * rememberSaveable) while another covers it, so Back finds it as it was left. Home and Digest, the two tabs at the
 * bottom, keep theirs until [startAfresh]; any other screen's goes when the screen is closed, so opened again it
 * starts at its top, and two of the same blog, say, have a place each.
 */
internal class OpenScreens(private val places: SaveableStateHolder, private val given: PlacesGiven) {
    private val entries = mutableStateListOf(opened(Screen.Home))

    init {
        // Android made the window anew (the phone was turned, say): only Home is open again, and only it and Digest
        // have their places back. The others' were kept with them, and nothing is left to close them
        for (n in 1..given.count) places.removeState(n)
        given.count = 0
    }

    val top: OpenScreen get() = entries.last()
    val size: Int get() = entries.size

    private fun opened(screen: Screen) = OpenScreen(screen, when (screen) {
        Screen.Home -> HOME
        Screen.Digest -> DIGEST
        else -> ++given.count
    })

    private fun forget(gone: OpenScreen) {
        if (gone.place != HOME && gone.place != DIGEST) places.removeState(gone.place)
    }

    fun go(screen: Screen) { entries.add(opened(screen)) }

    fun back() {
        if (entries.size > 1) forget(entries.removeAt(entries.lastIndex))
    }

    fun replaceTop(screen: Screen) {
        val was = top
        // Each letter typed makes a new Search, on the same screen
        if (screen is Screen.Search && was.screen is Screen.Search) {
            entries[entries.lastIndex] = OpenScreen(screen, was.place)
        } else {
            forget(was)
            entries[entries.lastIndex] = opened(screen)
        }
    }

    /** Closes everything over Home, which stays where it was. */
    fun backToHome() {
        for (gone in entries) forget(gone)
        entries.clear()
        entries.add(opened(Screen.Home))
    }

    /** Home at its top, with nothing kept: other blogs are to come. */
    fun startAfresh() {
        backToHome()
        forgetTabs()
    }

    /** Home and Digest start at their tops when next shown. */
    fun forgetTabs() {
        places.removeState(HOME)
        places.removeState(DIGEST)
    }

    /** Draws [content], a screen, with what it keeps held under [place]; null holds nothing. */
    @Composable
    fun Keeping(place: Any?, content: @Composable () -> Unit) {
        if (place == null) content() else places.SaveableStateProvider(place, content)
    }

    private companion object {
        const val HOME = "home"
        const val DIGEST = "digest"
    }
}

private val placesGivenSaver = Saver<PlacesGiven, Int>(save = { it.count }, restore = { PlacesGiven(it) })

@Composable
internal fun rememberOpenScreens(): OpenScreens {
    val places = rememberSaveableStateHolder()
    val given = rememberSaveable(saver = placesGivenSaver) { PlacesGiven(0) }
    return remember { OpenScreens(places, given) }
}

package io.github.reosam.rex.android

import io.github.reosam.rex.android.listen.ListenTestApp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Android builds the activity before attaching its context, so nothing made with it may ask for a context.
 * Part 2 of M7 did (the listening controls), and Rex closed on every start.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ListenTestApp::class)
class MainActivityConstructTest {
    @Test
    fun theActivityCanBeBuiltBeforeItHasAContext() {
        // buildActivity runs the constructor and property initialisers, as Android does, without attaching
        Robolectric.buildActivity(MainActivity::class.java)
    }
}

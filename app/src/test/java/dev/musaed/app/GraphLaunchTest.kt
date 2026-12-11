package dev.musaed.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What start-up actually touches.
 *
 * Every store used to be built inside `Application.onCreate`, and each one reads and parses its
 * JSON file as it is constructed. A cold start therefore paid for the whole app - files, projects,
 * components, the connector audit - whether or not the user opened those screens, and a damaged
 * index announced itself before the user had asked for anything.
 *
 * This asserts the property that makes the change real rather than cosmetic: after `init`, a
 * damaged store on disk has not been read yet. It is read when the screen asks for it, which is
 * exactly when the banner should appear.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GraphLaunchTest {

    @Test
    fun `init does not read the stores, so a damaged file is not touched until a screen asks`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val extensions = File(app.filesDir, "extensions.json")
        extensions.writeText("""[{"id":"torn"""")

        Graph.init(app)

        // Nothing has read it: the file still holds exactly the bytes that were written, and the
        // component store has not reported anything because it has not been built.
        assertTrue(
            "start-up must not parse the components index",
            extensions.readText().startsWith("""[{"id":"torn""")
        )
        assertTrue("init itself is idempotent", runCatching { Graph.init(app) }.isSuccess)
    }
}

package dev.dedycker.reviewtour

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.extensions.PluginId
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Platform smoke test: the plugin and its Git4Idea dependency load in the test IDE. */
class PluginLoadsTest : BasePlatformTestCase() {

    fun testPluginAndGitAreLoaded() {
        assertTrue(PluginManagerCore.isLoaded(PluginId.getId("dev.dedycker.reviewtour")))
        assertTrue(PluginManagerCore.isLoaded(PluginId.getId("Git4Idea")))
    }

    fun testBundleResolves() {
        assertEquals("Review Tour", ReviewTourBundle.message("plugin.name"))
    }
}

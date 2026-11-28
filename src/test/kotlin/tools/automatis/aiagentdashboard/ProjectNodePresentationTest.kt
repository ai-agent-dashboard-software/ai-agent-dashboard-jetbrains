package tools.automatis.aiagentdashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import tools.automatis.aiagentdashboard.model.ProjectEntry

class ProjectNodePresentationTest {
    @Test
    fun testNoHintWhenNamesAreUnique() {
        val shop = ProjectEntry("/work/a/shop", "shop", "/work/a/shop")
        val blog = ProjectEntry("/work/a/blog", "blog", "/work/a/blog")

        assertNull(ProjectNodePresentation.locationHint(shop, listOf(shop, blog)))
        assertNull(ProjectNodePresentation.locationHint(blog, listOf(shop, blog)))
    }

    @Test
    fun testHintIsTheFullLocationWhenNamesClash() {
        val first = ProjectEntry("/work/a/shop", "shop", "/work/a/shop")
        val second = ProjectEntry("/work/b/shop", "shop", "/work/b/shop")
        val all = listOf(first, second)

        assertEquals("/work/a/shop", ProjectNodePresentation.locationHint(first, all))
        assertEquals("/work/b/shop", ProjectNodePresentation.locationHint(second, all))
    }

    @Test
    fun testEntriesWithTheSameNameAndDifferentLocationsGetDifferentHints() {
        // A project name need not be the name of its directory, so two same-name projects can share a parent.
        val entries =
            listOf(
                ProjectEntry("/work/a/shop", "shop", "/work/a/shop"),
                ProjectEntry("/work/a/shop-copy", "shop", "/work/a/shop-copy"),
                ProjectEntry("/work/b/shop", "shop", "/work/b/shop"),
                ProjectEntry("/work/b/api", "shop", "/work/b/api"),
            )

        val hints = entries.map { ProjectNodePresentation.locationHint(it, entries) }

        assertFalse(hints.contains(null))
        assertEquals(entries.size, hints.toSet().size)
    }

    @Test
    fun testNamesThatDifferOnlyInCaseDoNotClash() {
        val first = ProjectEntry("/work/a/Shop", "Shop", "/work/a/Shop")
        val second = ProjectEntry("/work/b/shop", "shop", "/work/b/shop")

        assertNull(ProjectNodePresentation.locationHint(first, listOf(first, second)))
    }

    @Test
    fun testNoHintWithoutLocation() {
        val first = ProjectEntry("hash-1", "shop", null)
        val second = ProjectEntry("/work/b/shop", "shop", "/work/b/shop")

        assertNull(ProjectNodePresentation.locationHint(first, listOf(first, second)))
    }

    @Test
    fun testHintShortensTheUserHome() {
        val home = System.getProperty("user.home").replace('\\', '/').trimEnd('/')
        val first = ProjectEntry("$home/work/shop", "shop", "$home/work/shop")
        val second = ProjectEntry("/srv/shop", "shop", "/srv/shop")

        assertEquals("~/work/shop", ProjectNodePresentation.locationHint(first, listOf(first, second)))
    }
}

package com.yuanzhe.kotomo.settings

import androidx.datastore.preferences.core.mutablePreferencesOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests the settings app's options as data: each one changes the settings, is stored, and goes back to its default. */
class OptionPagesTest {
    private val defaults = Settings()
    private val options = (Page.entries.flatMap { it.cards } + Tab.entries.flatMap { it.cards }).flatMap { it.options.toList() }

    /** Another value for [option] in [s]; null for options that are not settings (links, drawn pieces). */
    private fun changed(option: Option, s: Settings): Settings? = when (option) {
        is Toggle -> option.set(s, !option.get(s))
        is Slide -> option.set(s, if (option.get(s) == option.range.last) option.range.first else option.range.last)
        is Pick -> option.set(s, (option.get(s) + 1) % option.names.size)
        is PickList -> option.set(s, (option.get(s) + 1) % option.names.size)
        is Several -> option.set(s, if (option.get(s).size > option.atLeast) option.get(s) - option.get(s).first() else option.names.indices.toSet())
        is Words -> option.set(s, "a=b")
        else -> null
    }

    /** Every option writes something the settings file keeps, and reading it gives the same settings. */
    @Test
    fun everyOptionIsStored() {
        options.forEachIndexed { i, option ->
            val next = changed(option, defaults) ?: return@forEachIndexed
            assertNotEquals("option $i changes nothing", defaults, next)
            val file = mutablePreferencesOf()
            SettingsFormat.write(file, defaults, next, 1L)
            assertEquals("option $i is not stored", next, SettingsFormat.read(file))
            assertEquals("option $i does not go back", defaults, option.restore(next, defaults))
        }
    }

    /** Every slider's default and both its ends lie on its steps, so a drag can always come back to them. */
    @Test
    fun slidersStepOntoTheirDefaults() {
        options.filterIsInstance<Slide>().forEach { slide ->
            val value = slide.get(defaults)
            if (slide.shown(defaults)) assertTrue("$value not in ${slide.range}", value in slide.range)
            if (value in slide.range) assertEquals("default $value, step ${slide.step} from ${slide.range}", 0, (value - slide.range.first) % slide.step)
            assertEquals(0, (slide.range.last - slide.range.first) % slide.step)
        }
    }

    /** A page's reset puts all its options back and touches no other page's. */
    @Test
    fun resetIsPerPage() {
        val all = options.fold(defaults) { s, option -> changed(option, s) ?: s }
        Page.entries.filter { it.cards.isNotEmpty() }.forEach { page ->
            val reset = page.cards.reset(all)
            assertTrue(page.name, !page.cards.changed(reset))
            val others = Page.entries.filter { it != page }.flatMap { it.cards }.flatMap { it.options.toList() }
                .filter { o -> page.cards.none { card -> card.options.any { it.title == o.title } } }
            others.forEach { assertEquals("${page.name} reset another page's option", it.restore(reset, all), reset) }
        }
    }

    /** Every page can be reached from its tab or from the page it belongs to. */
    @Test
    fun everyPageIsLinked() {
        Page.entries.filter { it.parent == null }.forEach { page ->
            assertTrue(page.name, page.tab.cards.any { card -> card.options.any { it is Link && it.page == page } })
        }
    }

    /** The first emoji's place and the engine's weight are each other's inverse. */
    @Test
    fun emojiPlaces() {
        assertEquals(6, emojiPlace(defaults.mixed.weightEmoji))
        (3..8).forEach { assertEquals(it, emojiPlace(emojiWeight(it))) }
    }
}

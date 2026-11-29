package dev.o9

import android.app.Application
import io.github.ninetailsflip.update.Updates
import life.furrer.nine.core.KeyHelp
import life.furrer.nine.core.Nine
import life.furrer.nine.core.NineApp
import life.furrer.nine.core.NineSurface

class O9Application : Application() {
    override fun onCreate() {
        super.onCreate()
        Nine.init(o9App)
        Updates.init(this, "NineTailsFlip/o9")
    }
}

private val o9App = NineApp(
    id = "o9",
    name = "O9",
    tagline = "Obsidian notes on 9 keys",
    settingsActivity = SettingsActivity::class.java,
    websiteUrl = "https://github.com/NineTailsFlip/o9",
    sourceUrl = "https://github.com/NineTailsFlip/o9",
    trackerUrl = "https://github.com/NineTailsFlip/o9/issues",
    surfaces = listOf(
        NineSurface(
            id = "",
            name = "O9",
            introText = """
                O9 ("Obsidian on 9 keys") reads an Obsidian vault — a folder of Markdown notes —
                on a keypad phone with no touchscreen, in the look and with the keys of the Nine
                apps. It only reads: nothing in the vault is ever changed.

                The first time, choose the vault's folder; Settings → Vault changes it. The
                browser lists its folders and notes; typing searches every note by name and,
                from three letters on, by text.

                A note reads as in Obsidian: headings, emphasis, lists and tasks, quotes and
                callouts, code, tables, pictures and embedded notes. Foldable callouts stay
                folded, so an answer stays hidden until OK opens it. Up and Down scroll; Left
                and Right select the links, tags and pictures on screen, and OK follows one —
                to another note, a heading, a web page. Back returns the way you came.

                "*" lists the notes linking to this one, the notes sharing its tags, and its
                contents.
            """.trimIndent(),
            keyMap = listOf(
                KeyHelp("— Vault —", ""),
                KeyHelp("Up / Down", "Move the selection."),
                KeyHelp("Left / Right", "Page up/down."),
                KeyHelp("OK", "Open the folder or note."),
                KeyHelp("2–9", "Search notes by name and text (T9)."),
                KeyHelp("#", "All tags."),
                KeyHelp("*", "Open the menu: tags, reload, settings."),
                KeyHelp("Hold *", "Open Settings."),
                KeyHelp("Back", "Clear the search; up one folder; leave."),
                KeyHelp("— Note —", ""),
                KeyHelp("Up / Down", "Scroll."),
                KeyHelp("Left / Right", "Select the previous/next link, tag or picture."),
                KeyHelp("OK", "Follow the link: a note, a heading, a web page; a tag lists its notes; a picture opens; a folded callout opens or folds."),
                KeyHelp("2 / 8", "Page up/down."),
                KeyHelp("1 / 7", "Top/end of the note."),
                KeyHelp("#", "Contents: jump to a heading."),
                KeyHelp("0", "The note's folder in the vault."),
                KeyHelp("*", "Open the menu: linked from, tags, contents, reload."),
                KeyHelp("Hold *", "Open Settings."),
                KeyHelp("Back", "The previous note or place; at the first, the vault."),
                KeyHelp("— Lists —", ""),
                KeyHelp("Up / Down, Left / Right", "Move, page."),
                KeyHelp("OK", "Open."),
                KeyHelp("Back", "Back."),
            ),
        ),
    ),
)

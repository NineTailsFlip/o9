package dev.o9

import android.content.Context
import life.furrer.nine.core.prefs.NinePrefs

/** O9's own settings, in the same prefs file as core's so Settings' Backup exports them together.
 *  The vault folder is the exception: a folder grant belongs to this phone, so a backup restored
 *  elsewhere asks for the folder again (see [dev.o9.vault.VaultStore.hasAccess]). */
object Prefs {
    private const val KEY_VAULT_URI = "vault_uri"
    private const val KEY_TEXT_SIZE = "text_size"
    private const val KEY_SHOW_PROPERTIES = "show_properties"
    private const val KEY_FOLD_CALLOUTS = "fold_callouts"

    const val DEFAULT_TEXT_SIZE = 16
    const val MIN_TEXT_SIZE = 12
    const val MAX_TEXT_SIZE = 24

    fun vaultUri(context: Context): String? = NinePrefs.of(context).getString(KEY_VAULT_URI, null)

    fun setVaultUri(context: Context, uri: String) {
        NinePrefs.of(context).edit().putString(KEY_VAULT_URI, uri).apply()
    }

    fun textSize(context: Context): Int =
        NinePrefs.of(context).getInt(KEY_TEXT_SIZE, DEFAULT_TEXT_SIZE).coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)

    fun setTextSize(context: Context, value: Int) {
        NinePrefs.of(context).edit().putInt(KEY_TEXT_SIZE, value).apply()
    }

    /** A note's frontmatter: a compact block above the text, or hidden. Shown by default. */
    fun showProperties(context: Context): Boolean = NinePrefs.of(context).getBoolean(KEY_SHOW_PROPERTIES, true)

    fun setShowProperties(context: Context, value: Boolean) {
        NinePrefs.of(context).edit().putBoolean(KEY_SHOW_PROPERTIES, value).apply()
    }

    /** `> [!question]-` callouts start folded, as in Obsidian: "check yourself" answers stay
     *  hidden until OK opens them. */
    fun foldCallouts(context: Context): Boolean = NinePrefs.of(context).getBoolean(KEY_FOLD_CALLOUTS, true)

    fun setFoldCallouts(context: Context, value: Boolean) {
        NinePrefs.of(context).edit().putBoolean(KEY_FOLD_CALLOUTS, value).apply()
    }
}

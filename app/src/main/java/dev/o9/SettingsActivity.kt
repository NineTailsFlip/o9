package dev.o9

import android.content.Intent
import android.view.KeyEvent
import dev.o9.vault.VaultPicker
import dev.o9.vault.VaultStore
import io.github.ninetailsflip.update.updatesSection
import life.furrer.nine.core.NineSurface
import life.furrer.nine.core.settings.NineSettingsActivity
import life.furrer.nine.core.settings.SettingsScreen

/** O9's Settings: the vault and how notes read; Theme, Backup and About come from :core like in
 *  every Nine app. */
class SettingsActivity : NineSettingsActivity() {
    override fun buildAppSections(screen: SettingsScreen, surface: NineSurface) {
        screen.section("Vault") {
            action("Folder", value = {
                if (VaultStore.hasAccess(this@SettingsActivity)) VaultStore.vault?.name ?: "chosen" else "not chosen"
            }) { VaultPicker.request() }
            action("Notes", value = {
                val vault = VaultStore.vault
                when {
                    VaultStore.isScanning -> "reading…"
                    vault == null -> "—"
                    else -> "${vault.noteFiles.size}, ${vault.tagNames.size} tags"
                }
            }) {
                VaultStore.rescan(this@SettingsActivity)
                refresh()
            }
        }
        screen.section("Reading") {
            intRange(
                label = "Text size",
                min = Prefs.MIN_TEXT_SIZE,
                max = Prefs.MAX_TEXT_SIZE,
                get = { Prefs.textSize(this@SettingsActivity) },
                set = { Prefs.setTextSize(this@SettingsActivity, it) },
            )
            toggle(
                label = "Properties",
                get = { Prefs.showProperties(this@SettingsActivity) },
                set = { Prefs.setShowProperties(this@SettingsActivity, it) },
                on = "shown",
                off = "hidden",
            )
            toggle(
                label = "Folded callouts",
                get = { Prefs.foldCallouts(this@SettingsActivity) },
                set = { Prefs.setFoldCallouts(this@SettingsActivity, it) },
                on = "closed",
                off = "open",
            )
        }
        updatesSection(screen, this, ::refresh)
    }

    private val vaultListener: () -> Unit = { refresh() }

    override fun onResume() {
        super.onResume()
        VaultStore.addListener(vaultListener)
    }

    override fun onPause() {
        super.onPause()
        VaultStore.removeListener(vaultListener)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handled = super.dispatchKeyEvent(event)
        VaultPicker.onKeyEvent(this, event)
        return handled
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (VaultPicker.handleResult(this, requestCode, resultCode, data)) refresh()
    }
}

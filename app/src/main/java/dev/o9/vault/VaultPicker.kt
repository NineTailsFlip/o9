package dev.o9.vault

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.DocumentsContract
import android.view.KeyEvent

/** Android's folder picker, for choosing the vault: the browser asks the first time, Settings
 *  whenever the user wants another one. The grant is kept across restarts.
 *
 *  It opens when OK is released, not pressed: opened on the press, the picker got the release
 *  and clicked whatever it had focused — confirmed on the phone, its "New folder" button. So
 *  [request] on OK's press and [onKeyEvent] from dispatchKeyEvent. */
object VaultPicker {
    private const val REQUEST = 4201
    private var pending = false

    fun request() {
        pending = true
    }

    /** Opens the picker on the release of the OK that [request]ed it. Never consumes the event. */
    fun onKeyEvent(activity: Activity, event: KeyEvent) {
        val ok = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
        if (pending && ok && event.action == KeyEvent.ACTION_UP) {
            pending = false
            open(activity)
        }
    }

    private fun open(activity: Activity) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            // Starts in Documents, where vaults usually are: the storage's top level is a folder
            // Android won't let an app have.
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents"))
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQUEST)
        } catch (_: ActivityNotFoundException) {
            // No DocumentsUI on this phone: there is nothing else to pick a folder with.
        }
    }

    /** @return true when this was the picker's answer and a vault was chosen. */
    fun handleResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST || resultCode != Activity.RESULT_OK) return false
        val uri = data?.data ?: return false
        return try {
            VaultStore.choose(activity, uri)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

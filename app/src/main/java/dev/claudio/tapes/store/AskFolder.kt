package dev.claudio.tapes.store

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContracts

/** Asks for a folder to read and write in: to Explore, the suite's own file manager, if it is here; otherwise to Android's picker. Both answer in the same way. */
class AskFolder : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent {
        val explore = Intent(ACTION).setPackage(EXPLORE).putExtra(DocumentsContract.EXTRA_INITIAL_URI, input)
        val pm = context.packageManager
        // Explore only answers who is signed by the same hand.
        val ours = pm.checkSignatures(context.packageName, EXPLORE) == PackageManager.SIGNATURE_MATCH && explore.resolveActivity(pm) != null
        return if (ours) explore else super.createIntent(context, input)
    }

    private companion object { const val EXPLORE = "dev.claudio.explore"; const val ACTION = "dev.claudio.explore.action.FOLDER" }
}

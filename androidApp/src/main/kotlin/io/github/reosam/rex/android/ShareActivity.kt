package io.github.reosam.rex.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Rex in Android's share sheet: takes the shared text, hands it to Rex and shows Rex as its launcher icon
 * would, over whatever was open there. It shows nothing itself.
 *
 * MainActivity doesn't take the share itself because the share sheet starts what it opens in a task of its
 * own, which would leave a second Rex beside the first, and because Android would hand the same share over
 * again when Rex is reopened from Recents.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Intent.ACTION_SEND) {
            applicationContext.rex.share(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty())
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                // Rex's own task, with the screen already there rather than a new one on top of it
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}

package h.Hchat.hooks.items.homebackground

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import h.Hchat.hooks.items.conversationgroup.ConversationGroupFileResultHooks
import java.util.concurrent.atomic.AtomicInteger

/** Owned by the displayed settings page; receive this Activity's result exactly once. */
internal class HomeBackgroundPicker(private val activity: Activity) {
    private var pending: ((Uri?) -> Unit)? = null
    private var code = 0
    private val hooks = ConversationGroupFileResultHooks({ owner, request, result, data ->
        if (owner === activity && request == code) finish(data?.data.takeIf { result == Activity.RESULT_OK })
    }, { owner, request -> if (owner === activity && request == code) finish(null) })

    fun launch(onResult: (Uri?) -> Unit) {
        check(pending == null)
        code = sequence.updateAndGet { if (it >= 0x7aff) 0x7a00 else it + 1 }
        pending = onResult
        try {
            check(hooks.ensure(activity.javaClass))
            val album = Intent("android.provider.action.PICK_IMAGES").setType("image/*")
            val document = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (Build.VERSION.SDK_INT < 33 || runCatching { activity.startActivityForResult(album, code) }.isFailure)
                activity.startActivityForResult(document, code)
        } catch (e: Exception) { close(); throw e }
    }

    private fun finish(uri: Uri?) {
        val callback = pending
        close()
        callback?.invoke(uri)
    }

    fun close() {
        pending = null
        hooks.clear()
    }

    private companion object { val sequence = AtomicInteger(0x7a00) }
}

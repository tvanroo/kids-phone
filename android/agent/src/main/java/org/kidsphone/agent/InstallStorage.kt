package org.kidsphone.agent

import android.content.Context
import android.system.ErrnoException
import android.system.OsConstants
import java.io.IOException

// Leave room for the agent's journal and Android while staging. Android may
// still require more space for extraction, optimization or another volume.
internal const val INSTALL_RESERVE = 64L * 1024 * 1024
internal const val STORAGE_MESSAGE =
    "Check available storage on the phone. Free space, sync and review approval before retrying."
internal class InstallSpaceUnavailable : IOException(STORAGE_MESSAGE)

internal fun Context.requireInstallSpace(bytes:Long) {
    require(bytes>=0)
    if(cacheDir.usableSpace-INSTALL_RESERVE < bytes)throw InstallSpaceUnavailable()
}

// Check before the first write and at least once per MiB without querying
// the filesystem on every short read from a document provider.
internal class StagingSpace(private val context:Context) {
    private var remaining=0L
    fun beforeWrite(count:Int) {
        require(count>0)
        if(remaining<count) {
            remaining=maxOf(count.toLong(),1024L*1024)
            context.requireInstallSpace(remaining)
        }
        remaining-=count
    }
}

internal fun Throwable.installFailure(fallback:String):String {
    val full=generateSequence(this) { it.cause }.take(10).any {
        it is InstallSpaceUnavailable || (it is ErrnoException && it.errno==OsConstants.ENOSPC)
    }
    return if(full)STORAGE_MESSAGE else fallback
}

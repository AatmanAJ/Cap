package so.cap.mobile.features.screenshot

import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * The files other apps get from Cap. Android's share sheet reads the one it is about to show, and
 * nothing else tells a window over other apps that the sheet is there.
 */
class SharedFiles : FileProvider() {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        reads.tryEmit(uri)
        return super.openFile(uri, mode)
    }

    companion object {
        private val reads = MutableSharedFlow<Uri>(extraBufferCapacity = 1)

        /** Every file as an app opens it. */
        val opened: SharedFlow<Uri> = reads
    }
}

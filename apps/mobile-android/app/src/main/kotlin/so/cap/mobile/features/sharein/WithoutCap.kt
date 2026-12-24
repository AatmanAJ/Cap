package so.cap.mobile.features.sharein

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/** Leaves Cap out of a share sheet for something that is already in Cap. */
internal fun Intent.withoutCap(context: Context): Intent =
    putExtra(
        Intent.EXTRA_EXCLUDE_COMPONENTS,
        arrayOf(ComponentName(context, ShareInActivity::class.java)),
    )

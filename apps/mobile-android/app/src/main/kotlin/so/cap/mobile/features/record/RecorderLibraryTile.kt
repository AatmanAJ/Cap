package so.cap.mobile.features.record

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import coil3.compose.asPainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Scale
import so.cap.kit.CapSummary
import so.cap.kit.SafeUrl
import so.cap.mobile.R
import so.cap.mobile.app.LibraryScope
import so.cap.mobile.app.SessionModel
import so.cap.mobile.designsystem.CapIcons
import so.cap.mobile.designsystem.CapMotion
import so.cap.mobile.designsystem.CapTheme
import so.cap.mobile.designsystem.CapType
import so.cap.mobile.designsystem.LocalCapEnvironment
import so.cap.mobile.designsystem.LocalImageLoader
import so.cap.mobile.designsystem.RemoteImage
import so.cap.mobile.designsystem.RemoteImageRequest
import so.cap.mobile.designsystem.thumbnailBucket

private val TileSize = 26.dp
private val TileShape = RoundedCornerShape(12.dp)

@Composable
fun rememberLatestCap(session: SessionModel): CapSummary? {
    val key = session.currentLibraryKey ?: return null
    val library = session.library(key)
    LifecycleStartEffect(library) {
        library.loadIfNeeded()
        onStopOrDispose { library.pausePolling() }
    }
    val folders = if (key.scope == LibraryScope.Personal) library.folders else emptyList()
    var inFolders by remember(library) { mutableStateOf(emptyList<CapSummary>()) }
    LaunchedEffect(library, folders) {
        val user = session.credentials.userId
        inFolders = session.foldered.known(user, folders)
        inFolders = session.foldered.newest(user, folders)
    }
    return (library.caps + inFolders).maxByOrNull { it.createdAt }
}

@Composable
internal fun RecorderLibraryTile(
    latest: CapSummary?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CapTheme.colors
    val label = stringResource(R.string.recorder_open_library)
    val state = latest?.let { stringResource(R.string.recorder_latest_cap, it.title) }
    Row(
        modifier
            .defaultMinSize(minHeight = CapTheme.touchTarget)
            .clip(TileShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag("recorder-library")
            .semantics {
                contentDescription = label
                if (state != null) stateDescription = state
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Crossfade(latestPicture(latest), animationSpec = CapMotion.fade(), label = "library tile") {
            Box(Modifier.size(TileSize), contentAlignment = Alignment.Center) {
                if (it == null) LibraryGlyph(colors.onCanvas)
                else
                    Image(
                        it,
                        null,
                        Modifier.fillMaxSize()
                            .clip(RoundedCornerShape(6.dp))
                            .testTag("recorder-library-thumbnail"),
                        contentScale = ContentScale.Crop,
                    )
            }
        }
        Text(
            stringResource(R.string.record_library),
            style = CapType.control,
            color = colors.onCanvas,
        )
    }
}

/** The picture once it can be drawn, so nothing empty stands in its place until then. */
@Composable
private fun latestPicture(latest: CapSummary?): Painter? {
    val request = latest?.let { thumbnailOf(it, TileSize) }
    val loader = LocalImageLoader.current
    if (request == null || loader == null) return null
    val context = LocalContext.current
    val key = request.storageKey
    var picture by remember {
        mutableStateOf(
            loader.memoryCache?.get(MemoryCache.Key(key))?.image?.let {
                key to it.asPainter(context)
            }
        )
    }
    LaunchedEffect(request, loader) {
        if (picture?.first == key) return@LaunchedEffect
        val result =
            loader.execute(
                ImageRequest.Builder(context)
                    .data(request.url)
                    .memoryCacheKey(key)
                    .diskCacheKey(request.cacheKey)
                    .size(request.maxPixelSize)
                    .scale(Scale.FIT)
                    .build()
            )
        picture = (result as? SuccessResult)?.image?.let { key to it.asPainter(context) }
    }
    return picture?.second
}

@Composable
internal fun RecordingThumbnail(
    cap: CapSummary,
    size: Dp,
    modifier: Modifier,
    fallback: @Composable () -> Unit,
) {
    RemoteImage(thumbnailOf(cap, size), modifier, placeholder = fallback)
}

@Composable
private fun thumbnailOf(cap: CapSummary, size: Dp): RemoteImageRequest? {
    val environment = LocalCapEnvironment.current
    val density = LocalDensity.current
    return SafeUrl.media(cap.thumbnailUrl, environment)?.let { url ->
        RemoteImageRequest(
            url = url,
            cacheKey =
                cap.thumbnailCacheKey ?: "cap-thumbnail:${cap.id}:${cap.updatedAt.toEpochMilli()}",
            maxPixelSize = thumbnailBucket(with(density) { size.toPx() }),
        )
    }
}

@Composable
private fun LibraryGlyph(tint: Color) {
    Icon(
        painterResource(CapIcons.Library),
        contentDescription = null,
        modifier = Modifier.size(24.dp).testTag("recorder-library-glyph"),
        tint = tint,
    )
}

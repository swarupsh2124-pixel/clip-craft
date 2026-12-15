package app.clipcraft

import android.content.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.*
import androidx.media3.ui.PlayerView
import java.io.File

data class Clip(val uri: Uri, val duration: Long, val start: Long = 0, val end: Long = duration) {
    fun item() = MediaItem.Builder().setUri(uri).setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build()
    ).build()
}

class MainActivity : ComponentActivity() {
    private var status by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var exported by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFC6F24E), onPrimary = Color(0xFF14180A),
                background = Color(0xFF0E0F13), surface = Color(0xFF181A21))) {
                Surface(Modifier.fillMaxSize()) { Editor() }
            }
        }
    }

    private fun durationOf(uri: Uri): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(this, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0
        } catch (e: Exception) { 0 } finally { r.release() }
    }

    @Composable
    private fun Editor() {
        var clips by remember { mutableStateOf(listOf<Clip>()) }
        val player = remember { ExoPlayer.Builder(this).build() }
        DisposableEffect(Unit) { onDispose { player.release() } }
        LaunchedEffect(clips) { player.setMediaItems(clips.map { it.item() }); player.prepare() }
        val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia(10)) { uris ->
            clips = clips + uris.map { Clip(it, durationOf(it)) }.filter { it.duration > 0 }
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
            AndroidView({ PlayerView(it).apply { this.player = player } }, Modifier.fillMaxWidth().height(300.dp))
            Button(enabled = !busy, onClick = {
                picker.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly))
            }) { Text("Add videos") }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                clips.forEachIndexed { i, c ->
                    Text("Clip ${i + 1}: ${c.start / 1000}s to ${c.end / 1000}s")
                    var range by remember(c) { mutableStateOf(c.start.toFloat()..c.end.toFloat()) }
                    RangeSlider(value = range, enabled = !busy, valueRange = 0f..c.duration.toFloat(),
                        onValueChange = { range = it },
                        onValueChangeFinished = {
                            val s = range.start.toLong(); val e = range.endInclusive.toLong()
                            if (e - s >= 500) clips = clips.toMutableList().also { it[i] = c.copy(start = s, end = e) }
                            else range = c.start.toFloat()..c.end.toFloat()
                        })
                    TextButton(enabled = !busy, onClick = { clips = clips.filterIndexed { n, _ -> n != i } }) { Text("Remove") }
                }
            }
            Text(status)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy && clips.isNotEmpty(), onClick = { player.pause(); export(clips) }) { Text("Export") }
                exported?.let { uri ->
                    OutlinedButton(onClick = {
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4")
                            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share"))
                    }) { Text("Share") }
                }
            }
        }
    }

    private fun export(clips: List<Clip>) {
        busy = true; exported = null; status = "Exporting. Keep the app open."
        val size = Presentation.createForWidthAndHeight(720, 1280, Presentation.LAYOUT_SCALE_TO_FIT)
        val items = clips.map { EditedMediaItem.Builder(it.item()).setEffects(Effects(emptyList(), listOf(size))).build() }
        val file = File(cacheDir, "export.mp4").apply { delete() }
        Transformer.Builder(this).addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) = save(file)
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                busy = false; status = "Export failed: ${exportException.errorCodeName}"
            }
        }).build().start(Composition.Builder(EditedMediaItemSequence.withAudioAndVideoFrom(items)).build(), file.path)
    }

    private fun save(file: File) {
        try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "ClipCraft_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ClipCraft")
            }
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
            contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            file.delete()
            exported = uri; status = "Saved to Movies/ClipCraft"
        } catch (e: Exception) { status = "Could not save: ${e.message}" }
        busy = false
    }
}

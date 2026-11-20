package com.soniscanningsolutions.instantx

import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

private val builtIns = linkedMapOf("Aurora" to R.raw.ambient_aurora, "Cedar" to R.raw.ambient_cedar, "Lunar" to R.raw.ambient_lunar)

internal class AudioLibrary(application: Application) : AndroidViewModel(application) {
    private val store = application.getSharedPreferences("audio", Context.MODE_PRIVATE)
    private val directory = File(application.filesDir, "music").apply { mkdirs() }
    private val manager = application.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it != AudioManager.AUDIOFOCUS_GAIN) stop() }.build()
    private var player: MediaPlayer? = null
    var tracks by mutableStateOf(runCatching {
        val data = JSONObject(store.getString("tracks", "{}") ?: "{}")
        data.keys().asSequence().filter { runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) }
            .associateWith(data::getString)
    }.getOrDefault(emptyMap()))
        private set
    var selected by mutableStateOf(store.getString("selected", "Aurora") ?: "Aurora")
        private set
    var volume by mutableFloatStateOf(store.getFloat("volume", 0.35f))
        private set
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun choose(id: String) {
        stop()
        selected = id
        store.edit().putString("selected", id).apply()
    }

    fun setLevel(level: Float) {
        volume = level
        player?.setVolume(level, level)
        store.edit().putFloat("volume", level).apply()
    }

    fun play() {
        stop()
        val app = getApplication<Application>()
        if (manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            error = "Audio is unavailable while another app is using it."
            return
        }
        val preparing = MediaPlayer()
        player = preparing
        runCatching {
            preparing.setAudioAttributes(attributes)
            val resource = builtIns[selected]
            if (resource != null) app.resources.openRawResourceFd(resource).use {
                preparing.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            } else {
                check(selected in tracks && File(directory, selected).isFile) { "The music file is missing." }
                preparing.setDataSource(File(directory, selected).absolutePath)
            }
            preparing.setOnPreparedListener {
                if (player === it) {
                    it.isLooping = true
                    it.setVolume(volume, volume)
                    runCatching { it.start() }.onSuccess { playing = true }.onFailure {
                        stop(); error = "This audio file could not be played."
                    }
                }
            }
            preparing.setOnErrorListener { failed, _, _ ->
                if (player === failed) { stop(); error = "This audio file is unreadable or unsupported." }
                true
            }
            preparing.prepareAsync()
        }.onFailure { stop(); error = it.localizedMessage ?: "This audio file could not be opened." }
    }

    fun stop() {
        player?.release()
        player = null
        playing = false
        manager.abandonAudioFocusRequest(focus)
    }

    fun import(uri: Uri) {
        if (loading) return
        loading = true
        viewModelScope.launch {
            val id = UUID.randomUUID().toString()
            val target = File(directory, id)
            val resolver = getApplication<Application>().contentResolver
            runCatching {
                val name = withContext(Dispatchers.IO) {
                    val label = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: "Imported Music"
                    requireNotNull(resolver.openInputStream(uri)).use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(32 * 1024)
                            var written = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                written += count
                                check(written <= 96L * 1024 * 1024) { "Choose an audio file under 96 MB." }
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    validateAudio(target)
                    label.take(100)
                }
                tracks = tracks + (id to name)
                saveTracks()
            }.onFailure {
                withContext(Dispatchers.IO) { target.delete() }
                error = it.localizedMessage ?: "The selected music could not be imported."
            }
            loading = false
        }
    }

    fun rename(id: String, name: String) {
        if (id !in tracks || name.isBlank()) return
        tracks = tracks + (id to name.trim().take(100))
        saveTracks()
    }

    fun delete(id: String) {
        if (id !in tracks) return
        if (selected == id) choose("Aurora")
        File(directory, id).delete()
        tracks = tracks - id
        saveTracks()
    }

    fun exportMetadata() = JSONObject().put("tracks", JSONObject(tracks))
        .put("selected", selected).put("volume", volume.toDouble())

    fun exportFiles() = tracks.keys.associateWith { File(directory, it) }

    suspend fun stage(files: Map<String, File>): Map<String, String> = withContext(Dispatchers.IO) {
        val converted = linkedMapOf<String, String>()
        try {
            for ((id, source) in files) {
                validateAudio(source)
                val target = UUID.randomUUID().toString()
                converted[id] = target
                source.copyTo(File(directory, target))
            }
        } catch (failure: Exception) {
            discardStage(converted)
            throw failure
        }
        converted
    }

    fun discardStage(files: Map<String, String>) { files.values.forEach { File(directory, it).delete() } }

    fun restore(data: JSONObject, files: Map<String, String>) {
        stop()
        val previous = tracks.keys
        val names = data.getJSONObject("tracks")
        tracks = files.entries.associate { (old, new) -> new to names.getString(old) }
        val requested = data.optString("selected", "Aurora")
        selected = files[requested] ?: requested.takeIf { it in builtIns } ?: "Aurora"
        volume = data.getDouble("volume").toFloat()
        store.edit().putString("tracks", JSONObject(tracks).toString())
            .putString("selected", selected).putFloat("volume", volume).apply()
        previous.forEach { File(directory, it).delete() }
    }

    private fun validateAudio(file: File) {
        val metadata = android.media.MediaMetadataRetriever()
        try {
            metadata.setDataSource(file.absolutePath)
            check(metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes") {
                "The selected file does not contain supported audio."
            }
        } finally { metadata.release() }
    }

    private fun saveTracks() { store.edit().putString("tracks", JSONObject(tracks).toString()).apply() }
    override fun onCleared() { stop() }
}

@Composable
internal fun BindAudioLifecycle(audio: AudioLibrary) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, audio) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) audio.stop() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); audio.stop() }
    }
}

@Composable
internal fun MusicSettings(audio: AudioLibrary) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(audio::import)
    }
    var renaming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val names = builtIns.keys.associateWith { it } + audio.tracks
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton({ expanded = true }) { Text("Music · ${names[audio.selected] ?: "Missing Track"}") }
    DropdownMenu(expanded, { expanded = false }) {
        names.forEach { (id, label) ->
            DropdownMenuItem(text = { Text(label) }, onClick = { expanded = false; audio.choose(id) })
        }
    }
    Text("Music Volume")
    Slider(value = audio.volume, onValueChange = audio::setLevel)
    FlowActions {
        Action(if (audio.playing) "Stop" else "Play") { if (audio.playing) audio.stop() else audio.play() }
        Action("Import Music", enabled = !audio.loading) { picker.launch(arrayOf("audio/*")) }
        if (audio.selected in audio.tracks) {
            TextButton({ name = audio.tracks.getValue(audio.selected); renaming = true }) { Text("Rename") }
            TextButton({ audio.delete(audio.selected) }) { Text("Delete") }
        }
    }
    if (audio.loading) LinearProgressIndicator()
    if (renaming) AlertDialog(onDismissRequest = { renaming = false }, title = { Text("Rename Music") },
        text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }) },
        confirmButton = { Action("Save", enabled = name.isNotBlank()) { audio.rename(audio.selected, name); renaming = false } },
        dismissButton = { TextButton({ renaming = false }) { Text("Cancel") } })
    audio.error?.let { error ->
        AlertDialog(onDismissRequest = { audio.error = null }, title = { Text("Audio") }, text = { Text(error) },
            confirmButton = { Action("OK") { audio.error = null } })
    }
}

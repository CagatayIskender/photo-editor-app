package com.aurum.app.data

import android.content.Context
import android.util.Log
import com.aurum.core.Preset
import com.aurum.core.PresetFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** The user's presets, stored as one JSON array in the same shape iOS uses. */
class PresetStore(context: Context) {
    private val _presets = MutableStateFlow<List<Preset>>(emptyList())
    val presets: StateFlow<List<Preset>> = _presets
    private val file = PresetFile(File(context.filesDir, "presets.json")) { _presets.value = it }
    /** A link reopening a just-deleted preset must run after the deletion. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val disk = Dispatchers.IO.limitedParallelism(1)

    suspend fun refresh() = onDisk { file.refresh() }

    suspend fun add(preset: Preset) = onDisk { file.add(preset) }

    suspend fun delete(id: UUID) = onDisk { file.delete(id) }

    private suspend fun onDisk(action: () -> Unit): Boolean = withContext(disk) {
        try {
            action()
            true
        } catch (e: IOException) {
            Log.w("AURUM", "presets unavailable", e)
            false
        }
    }
}

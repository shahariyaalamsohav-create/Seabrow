package tech.xvanturing.freeproxy.mtool

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.mToolNotepadStore: DataStore<Preferences> by preferencesDataStore(name = "mtool_notepad")

class MToolNotepadRepository(context: Context) {

    private val store = context.applicationContext.mToolNotepadStore

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val notes: Flow<List<NoteEntry>> = store.data.map { prefs ->
        val raw = prefs[KEY_NOTES]
        if (raw.isNullOrEmpty()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<NoteEntry>>(raw) }
                .getOrDefault(emptyList())
                .sortedByDescending { it.updatedAtMs }
        }
    }

    suspend fun upsertNote(note: NoteEntry) {
        val updatedNote = note.copy(updatedAtMs = System.currentTimeMillis())
        store.edit { prefs ->
            val current = decodeNotes(prefs[KEY_NOTES]).toMutableList()
            val existingIndex = current.indexOfFirst { it.id == updatedNote.id }
            if (existingIndex >= 0) {
                current[existingIndex] = updatedNote
            } else {
                current.add(0, updatedNote)
            }
            prefs[KEY_NOTES] = json.encodeToString(current)
        }
    }

    suspend fun deleteNote(id: String) {
        store.edit { prefs ->
            val updated = decodeNotes(prefs[KEY_NOTES]).filterNot { it.id == id }
            prefs[KEY_NOTES] = json.encodeToString(updated)
        }
    }

    private fun decodeNotes(raw: String?): List<NoteEntry> {
        if (raw.isNullOrEmpty()) return emptyList()
        return runCatching { json.decodeFromString<List<NoteEntry>>(raw) }.getOrDefault(emptyList())
    }

    private companion object {
        val KEY_NOTES = stringPreferencesKey("notes_json")
    }
}

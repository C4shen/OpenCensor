package com.opencensor.app.data.repository

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.opencensor.app.R
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorPreset
import com.opencensor.app.data.model.FacePresetDefaults
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.presetDataStore by preferencesDataStore(
    name = "opencensor_presets",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

/**
 * Repository contract for reading and persisting custom [CensorPreset] definitions.
 */
interface PresetRepository {
    val presetsFlow: Flow<List<CensorPreset>>
    suspend fun savePreset(
        name: String,
        config: CensorConfig,
        faceDefaults: FacePresetDefaults? = null
    ): CensorPreset
    suspend fun deletePreset(presetId: String)
}

/**
 * DataStore-backed implementation of [PresetRepository].
 *
 * Uses explicit Result decoding so corrupted preference payloads are logged and preserved
 * rather than silently wiped during subsequent writes.
 */
class DataStorePresetRepository(
    private val dataStore: DataStore<Preferences>,
    private val defaultPresetNameProvider: () -> String,
    private val json: Json = DefaultJson
) : PresetRepository {

    constructor(context: Context) : this(
        dataStore = context.applicationContext.presetDataStore,
        defaultPresetNameProvider = {
            context.applicationContext.getString(R.string.custom_preset_default)
        }
    )

    private val customPresetsKey = stringPreferencesKey("custom_presets_json")

    override val presetsFlow: Flow<List<CensorPreset>> = dataStore.data.map { prefs ->
        val customPresets = decodeCustomPresets(prefs[customPresetsKey]).getOrDefault(emptyList())
        CensorPreset.BUILT_IN_PRESETS + customPresets
    }

    override suspend fun savePreset(
        name: String,
        config: CensorConfig,
        faceDefaults: FacePresetDefaults?
    ): CensorPreset {
        val resolvedName = name.trim().ifEmpty { defaultPresetNameProvider() }
        val newPreset = CensorPreset(
            id = "custom_${UUID.randomUUID()}",
            name = resolvedName,
            config = config,
            isBuiltIn = false,
            faceDefaults = faceDefaults
        )
        dataStore.edit { prefs ->
            val currentList = decodeCustomPresets(prefs[customPresetsKey]).getOrElse { err ->
                throw IllegalStateException("Cannot modify presets: stored JSON is unreadable", err)
            }
            prefs[customPresetsKey] = json.encodeToString(currentList + newPreset)
        }
        return newPreset
    }

    override suspend fun deletePreset(presetId: String) {
        dataStore.edit { prefs ->
            val currentRaw = prefs[customPresetsKey] ?: return@edit
            val currentList = decodeCustomPresets(currentRaw).getOrElse { err ->
                throw IllegalStateException("Cannot delete preset: stored JSON is unreadable", err)
            }
            prefs[customPresetsKey] = json.encodeToString(currentList.filterNot { it.id == presetId })
        }
    }

    private fun decodeCustomPresets(raw: String?): Result<List<CensorPreset>> {
        if (raw.isNullOrBlank()) return Result.success(emptyList())
        return runCatching {
            json.decodeFromString<List<CensorPreset>>(raw)
        }.onFailure { err ->
            Log.w(TAG, "Failed to decode custom presets JSON", err)
        }
    }

    private companion object {
        const val TAG = "PresetRepository"
        val DefaultJson = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }
    }
}

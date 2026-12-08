package com.yamstack.viim.maintenance

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.yamstack.viim.core.VehicleType
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

enum class MaintenanceTaskKind {
    OIL, BRAKES, TIRES, CHAIN;
    fun defaultIntervalKm(vehicle: VehicleType): Double = when (this) {
        OIL -> if (vehicle == VehicleType.MOTO) 3000.0 else 5000.0
        CHAIN -> if (vehicle == VehicleType.VELO) 1500.0 else 5000.0
        BRAKES -> when (vehicle) { VehicleType.MOTO -> 10000.0; VehicleType.VELO -> 3000.0; VehicleType.VOITURE -> 20000.0 }
        TIRES -> when (vehicle) { VehicleType.MOTO -> 15000.0; VehicleType.VELO -> 4000.0; VehicleType.VOITURE -> 40000.0 }
    }
    companion object {
        fun defaults(vehicle: VehicleType) = when (vehicle) {
            VehicleType.MOTO -> listOf(OIL, CHAIN, BRAKES, TIRES)
            VehicleType.VOITURE -> listOf(OIL, BRAKES, TIRES)
            VehicleType.VELO -> listOf(CHAIN, BRAKES, TIRES)
        }
    }
}

data class MaintenanceTaskState(val kind: MaintenanceTaskKind, val intervalKm: Double, val lastServiceOdometerKm: Double? = null, val lastServiceDateMs: Long? = null)
sealed interface MaintenanceStatus {
    data object NeedsOdometer : MaintenanceStatus
    data object NotTracked : MaintenanceStatus
    data class Ok(val remainingKm: Double) : MaintenanceStatus
    data class DueSoon(val remainingKm: Double) : MaintenanceStatus
    data class Overdue(val kmOverdue: Double) : MaintenanceStatus
    companion object {
        fun compute(task: MaintenanceTaskState, odometerKm: Double?): MaintenanceStatus {
            if (odometerKm == null) return NeedsOdometer
            val last = task.lastServiceOdometerKm ?: return NotTracked
            val remaining = last + task.intervalKm - odometerKm
            return when {
                remaining < 0 -> Overdue(-remaining)
                remaining <= max(task.intervalKm * .1, 200.0) -> DueSoon(remaining)
                else -> Ok(remaining)
            }
        }
    }
}

/** State is updated transactionally; a vehicle change seeds a new task list. */
class MaintenanceStore(private val dataStore: DataStore<Preferences>) {
    private val stateKey = stringPreferencesKey("viim.maintenance.v1")
    private data class Stored(val vehicle: VehicleType, val tasks: List<MaintenanceTaskState>)
    suspend fun configure(vehicle: VehicleType): List<MaintenanceTaskState> {
        var result: List<MaintenanceTaskState> = emptyList()
        dataStore.edit { prefs ->
            val previous = decode(prefs[stateKey])
            val state = if (previous?.vehicle == vehicle) previous else Stored(vehicle,
                MaintenanceTaskKind.defaults(vehicle).map { MaintenanceTaskState(it, it.defaultIntervalKm(vehicle)) })
            result = state.tasks
            prefs[stateKey] = encode(state)
        }
        return result
    }
    suspend fun tasks(): List<MaintenanceTaskState> = decode(dataStore.data.first()[stateKey])?.tasks ?: emptyList()
    suspend fun markServiced(kind: MaintenanceTaskKind, odometerKm: Double, dateMs: Long = System.currentTimeMillis()) = update { state ->
        state.copy(tasks = state.tasks.map { if (it.kind == kind) it.copy(lastServiceOdometerKm = odometerKm, lastServiceDateMs = dateMs) else it })
    }
    suspend fun updateInterval(kind: MaintenanceTaskKind, intervalKm: Double) {
        if (!intervalKm.isFinite() || intervalKm < 100) return
        update { state -> state.copy(tasks = state.tasks.map { if (it.kind == kind) it.copy(intervalKm = intervalKm) else it }) }
    }
    private suspend fun update(transform: (Stored) -> Stored) {
        dataStore.edit { prefs -> decode(prefs[stateKey])?.let { prefs[stateKey] = encode(transform(it)) } }
    }
    private fun encode(state: Stored): String {
        val tasks = JSONArray()
        state.tasks.forEach { task -> tasks.put(JSONObject().put("kind", task.kind.name).put("intervalKm", task.intervalKm)
            .put("odometerKm", task.lastServiceOdometerKm ?: JSONObject.NULL).put("dateMs", task.lastServiceDateMs ?: JSONObject.NULL)) }
        return JSONObject().put("vehicle", state.vehicle.storageValue).put("tasks", tasks).toString()
    }
    private fun decode(value: String?): Stored? = try {
        if (value == null) null else {
            val objectValue = JSONObject(value)
            val vehicle = VehicleType.entries.first { it.storageValue == objectValue.getString("vehicle") }
            val array = objectValue.getJSONArray("tasks")
            Stored(vehicle, List(array.length()) { index ->
                val task = array.getJSONObject(index)
                MaintenanceTaskState(MaintenanceTaskKind.valueOf(task.getString("kind")), task.getDouble("intervalKm"),
                    if (task.isNull("odometerKm")) null else task.getDouble("odometerKm"),
                    if (task.isNull("dateMs")) null else task.getLong("dateMs"))
            })
        }
    } catch (_: Exception) { null }
}

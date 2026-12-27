// GCM Reader — Ottai driver
// OttaiRegistry.kt — slim on-phone storage for the Ottai account session and sensor materials.
//
// Adapted from JugglucoNG's OttaiRegistry.kt (GPL-3.0-or-later, https://github.com/ctqvva/JugglucoNG).
// Only the account/session storage and the material types the cloud client needs are kept.

package com.aes.gcm.ottai

import android.content.Context
import android.content.SharedPreferences
import com.aes.gcm.data.ReadingRepository
import java.security.SecureRandom

/**
 * Ottai's older responses use epoch milliseconds, while the CN V3 bind response echoes the
 * official request's epoch-seconds activeTime. Keep the persistence/export contract uniformly ms.
 */
internal fun normalizeOttaiActiveTimeMs(value: Long): Long =
    if (value in 1L..9_999_999_999L) value * 1_000L else value

object OttaiRegistry {

    enum class SessionProfile {
        WATCH,
        CN_PHONE,
        /** Ottai Global's phone app identity (appName "ottai"); see OttaiCloudClient.sessionIdentity. */
        GLOBAL_PHONE,
    }

    data class DeviceMaterials(
        val keyAHex: String,        // decrypted, 192 hex -> 6 auth keys
        val method: String,         // decrypted RPN expression
        val coefficient: String,    // decrypted CSV
        val activeTimeMs: Long,
        val deviceVersion: String,
        val deviceId: Int,
        val activeExpireTimeMs: Long = 0L,
        val retainTimeMs: Long = 0L,
        val preheatPeriodMs: Long = 0L,
        val calibrationValueK: Double? = null,
        val calibrationValueB: Double? = null,
    ) {
        val authKeys: List<ByteArray>? get() = OttaiCrypto.parseAuthKeys(keyAHex)
        val coefficients: List<Double>
            get() = coefficient.split(',').mapNotNull { it.trim().toDoubleOrNull() }
        val hasAll: Boolean get() = keyAHex.isNotBlank() && method.isNotBlank() && activeTimeMs > 0L
    }

    private const val PREFS_NAME = "ottai"
    private const val SET_UPS = "sensor_set_ups"
    private const val CN_COMMON_DEVICE_ID_LENGTH = 32
    private const val CN_COMMON_DEVICE_ID_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

    // Secrets (token, glucoseSecretKey, materials) live in app-private storage; allowBackup is off.
    private fun prefs(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @JvmStatic fun loadAccessToken(c: Context): String =
        prefs(c).getString(OttaiConstants.PREF_ACCESS_TOKEN, null).orEmpty()
    @JvmStatic fun saveAccessToken(c: Context, v: String?) {
        prefs(c).edit().putString(OttaiConstants.PREF_ACCESS_TOKEN, v).apply()
    }

    @JvmStatic fun loadGlucoseSecretKey(c: Context): String =
        prefs(c).getString(OttaiConstants.PREF_GLUCOSE_SECRET, null).orEmpty()
    @JvmStatic fun saveGlucoseSecretKey(c: Context, v: String?) {
        prefs(c).edit().putString(OttaiConstants.PREF_GLUCOSE_SECRET, v).apply()
    }

    @JvmStatic fun loadUserId(c: Context): String =
        prefs(c).getString(OttaiConstants.PREF_USER_ID, null).orEmpty()
    @JvmStatic fun saveUserId(c: Context, v: String?) {
        prefs(c).edit().putString(OttaiConstants.PREF_USER_ID, v).apply()
    }

    @JvmStatic fun loadAccountLogin(c: Context): String =
        prefs(c).getString(OttaiConstants.PREF_ACCOUNT_LOGIN, null).orEmpty()
    @JvmStatic fun saveAccountLogin(c: Context, v: String?) {
        prefs(c).edit().putString(OttaiConstants.PREF_ACCOUNT_LOGIN, v).apply()
    }

    @JvmStatic fun loadApiBase(c: Context): String = normalizeApiBase(prefs(c).getString(OttaiConstants.PREF_API_BASE, null))
    @JvmStatic fun saveApiBase(c: Context, v: String) {
        prefs(c).edit().putString(OttaiConstants.PREF_API_BASE, v).apply()
    }

    internal fun normalizeApiBase(stored: String?): String {
        val trimmed = stored?.trim()
        return when (trimmed) {
            // GCM Reader defaults to Ottai Global (Australia and other non-China markets).
            null, "" -> OttaiConstants.API_BASE_GLOBAL
            OttaiConstants.API_BASE_SYAI_LEGACY -> OttaiConstants.API_BASE_SYAI
            else -> trimmed
        }
    }

    internal fun parseSessionProfile(stored: String?): SessionProfile =
        runCatching { SessionProfile.valueOf(stored ?: SessionProfile.WATCH.name) }.getOrDefault(SessionProfile.WATCH)

    @JvmStatic fun loadSessionProfile(c: Context): SessionProfile =
        parseSessionProfile(prefs(c).getString(OttaiConstants.PREF_SESSION_PROFILE, null))

    @JvmStatic fun saveSessionProfile(c: Context, profile: SessionProfile?) {
        prefs(c).edit().apply {
            if (profile == null) remove(OttaiConstants.PREF_SESSION_PROFILE)
            else putString(OttaiConstants.PREF_SESSION_PROFILE, profile.name)
        }.apply()
    }

    @JvmStatic fun saveLastValidatedDeviceVersion(c: Context, sensorId: String, version: String) {
        val v = version.trim()
        if (sensorId.isBlank() || v.isEmpty()) return
        prefs(c).edit().putString("ottai_v3_validated_version_$sensorId", v).apply()
    }

    @JvmStatic fun loadLastValidatedDeviceVersion(c: Context, sensorId: String): String? =
        prefs(c).getString("ottai_v3_validated_version_$sensorId", null)?.trim()?.ifEmpty { null }

    /** Stable per-install device id used in the cloud signature + deviceId header. */
    @JvmStatic fun loadOrCreateDeviceId(c: Context): String {
        val existing = prefs(c).getString(OttaiConstants.PREF_SELF_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        prefs(c).edit().putString(OttaiConstants.PREF_SELF_DEVICE_ID, generated).apply()
        return generated
    }

    /** CN-backend header id (unused for Global accounts, kept so the shared client compiles). */
    @JvmStatic fun loadCnHeaderDeviceId(c: Context): String {
        val p = prefs(c)
        p.getString(OttaiConstants.PREF_CN_COMMON_DEVICE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val random = SecureRandom()
        val generated = "g:" + buildString {
            repeat(CN_COMMON_DEVICE_ID_LENGTH) {
                append(CN_COMMON_DEVICE_ID_ALPHABET[random.nextInt(CN_COMMON_DEVICE_ID_ALPHABET.length)])
            }
        }
        p.edit().putString(OttaiConstants.PREF_CN_COMMON_DEVICE_ID, generated).apply()
        return generated
    }

    // ---- Per-sensor materials (keys, formula) fetched once per sensor ----

    fun saveMaterials(c: Context, sensorId: String, m: DeviceMaterials) {
        val o = org.json.JSONObject()
            .put("keyA", m.keyAHex).put("method", m.method).put("coefficient", m.coefficient)
            .put("activeTimeMs", m.activeTimeMs).put("deviceVersion", m.deviceVersion).put("deviceId", m.deviceId)
            .put("activeExpireTimeMs", m.activeExpireTimeMs).put("retainTimeMs", m.retainTimeMs)
            .put("preheatPeriodMs", m.preheatPeriodMs)
        m.calibrationValueK?.let { o.put("calK", it) }
        m.calibrationValueB?.let { o.put("calB", it) }
        prefs(c).edit().putString("materials_$sensorId", o.toString()).apply()
    }

    fun loadMaterials(c: Context, sensorId: String): DeviceMaterials? {
        val raw = prefs(c).getString("materials_$sensorId", null) ?: return null
        return runCatching {
            val o = org.json.JSONObject(raw)
            DeviceMaterials(
                keyAHex = o.getString("keyA"),
                method = o.getString("method"),
                coefficient = o.optString("coefficient"),
                activeTimeMs = o.getLong("activeTimeMs"),
                deviceVersion = o.optString("deviceVersion"),
                deviceId = o.optInt("deviceId"),
                activeExpireTimeMs = o.optLong("activeExpireTimeMs"),
                retainTimeMs = o.optLong("retainTimeMs"),
                preheatPeriodMs = o.optLong("preheatPeriodMs"),
                calibrationValueK = if (o.has("calK")) o.getDouble("calK") else null,
                calibrationValueB = if (o.has("calB")) o.getDouble("calB") else null,
            )
        }.getOrNull()
    }

    /** Set when the sensor needs the server-mediated V3 handshake to obtain its keys. */
    fun saveV3Pending(c: Context, sensorId: String, pending: Boolean) {
        prefs(c).edit().putBoolean("v3_pending_$sensorId", pending).apply()
    }
    fun isV3Pending(c: Context, sensorId: String): Boolean = prefs(c).getBoolean("v3_pending_$sensorId", false)

    /** The sensor GCM Reader reads: canonical 12-hex id and the Android BLE address. */
    fun saveCurrentSensor(c: Context, sensorId: String?, address: String?) {
        val sets = sensorSetUps(c) + if (sensorId.isNullOrBlank()) 0 else 1
        prefs(c).edit().putString("current_sensor", sensorId).putString("current_address", address).putInt(SET_UPS, sets).apply()
        // From now on this phone has a sensor, before its first reading too.
        ReadingRepository.sensorWasSetUp()
    }

    /** The user tapped to start reading the sensor that is set up here. That counts like setting it up again. */
    fun sensorStartedByTheUser(c: Context) {
        prefs(c).edit().putInt(SET_UPS, sensorSetUps(c) + 1).apply()
        ReadingRepository.sensorWasSetUp()
    }

    /** How many times a sensor was set up on this phone. Older versions did not count: then 1 when there is one. */
    fun sensorSetUps(c: Context): Int =
        maxOf(runCatching { prefs(c).getInt(SET_UPS, 0) }.getOrDefault(0), if (runCatching { loadCurrentSensorId(c) }.getOrNull() == null) 0 else 1)
    fun loadCurrentSensorId(c: Context): String? = prefs(c).getString("current_sensor", null)?.takeIf { it.isNotBlank() }
    fun loadCurrentAddress(c: Context): String? = prefs(c).getString("current_address", null)?.takeIf { it.isNotBlank() }
}

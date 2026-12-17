// GCM Reader — Ottai driver
// OttaiSetup.kt — read-only cloud steps: sign in, then fetch the keys and formula of the
// sensor already bound to the account by the official Ottai app.
//
// Never binds, unbinds or activates anything. Uses JugglucoNG's ported OttaiCloudClient.

package com.aes.gcm.ottai

import android.content.Context

object OttaiSetup {

    private const val TAG = "OttaiSetup"

    data class Result(val ok: Boolean, val message: String, val sensorId: String? = null)

    fun isSignedIn(ctx: Context): Boolean =
        OttaiRegistry.loadAccessToken(ctx).isNotBlank() && OttaiRegistry.loadGlucoseSecretKey(ctx).isNotBlank()

    fun signedInAs(ctx: Context): String = OttaiRegistry.loadAccountLogin(ctx)

    /** Blocking: call off the main thread. The password is only sent to Ottai and never stored. */
    fun signIn(ctx: Context, email: String, password: String): Result {
        OttaiRegistry.saveApiBase(ctx, OttaiConstants.API_BASE_GLOBAL)
        val r = runCatching { OttaiCloudClient.passwordLogin(ctx, email.trim(), password) }.getOrNull()
        if (r?.ok == true) {
            OttaiRegistry.saveAccountLogin(ctx, email.trim())
            Log.i(TAG, "signed in")
            return Result(true, "Signed in")
        }
        val why = OttaiCloudClient.lastFailure?.text.orEmpty()
        Log.w(TAG, "sign-in failed: $why")
        return Result(false, if (why.isBlank()) "Sign-in failed. Check your email and password." else "Sign-in failed: $why")
    }

    fun signOut(ctx: Context) {
        OttaiCloudClient.clearSession(ctx)
        OttaiRegistry.saveApiBase(ctx, OttaiConstants.API_BASE_GLOBAL)
    }

    /**
     * Blocking. Asks Ottai which sensor this account is using and gets its keys and formula,
     * the same way JugglucoNG does: device validation first, then the account's binding.
     * Newer M8 firmware withholds the keys until a server-mediated Bluetooth handshake (V3);
     * then the sensor is remembered with [OttaiRegistry.isV3Pending] and the reader does it.
     * Re-run after starting each new sensor.
     */
    fun findBoundSensor(ctx: Context): Result {
        if (!isSignedIn(ctx)) return Result(false, "Sign in to your Ottai account first.")
        val binding = runCatching { OttaiCloudClient.getBindDeviceLenient(ctx) }.getOrNull()
        if (binding?.failure?.isTokenInvalid == true) return expired(ctx)
        val bound = binding?.value?.takeIf { it.mac.isNotBlank() }
        if (bound == null) {
            Log.w(TAG, "no bound sensor: ${binding?.failure?.text}")
            return Result(
                false,
                if (binding?.failure == null) "No running sensor on this account. Start the sensor in the Ottai app first."
                else "Couldn't get the sensor from Ottai: ${binding.failure.text}",
            )
        }
        val mac = OttaiConstants.canonicalSensorId(bound.mac)
        OttaiRegistry.saveCurrentSensor(ctx, mac, OttaiConstants.macWithColons(mac))

        // 1. The binding itself may already carry the keys.
        var materials = bound.takeIf { it.keyA.isNotBlank() }?.let { OttaiCloudClient.toMaterials(ctx, mac, it) }
        // 2. Otherwise device validation (V2, falling back to V3) may.
        var needsV3 = false
        if (materials == null) {
            val v = runCatching { OttaiCloudClient.validateForSetupWithResult(ctx, mac) }.getOrNull()
            if (v?.failure?.isTokenInvalid == true) return expired(ctx)
            materials = v?.value?.device?.takeIf { it.keyA.isNotBlank() }?.let { OttaiCloudClient.toMaterials(ctx, mac, it) }
            needsV3 = materials == null && (v?.value?.requiresV3Bind == true || v?.failure?.isOtaUpgradeRequired == true)
            Log.i(TAG, "validation keys=${materials != null} v3=$needsV3 failure=${v?.failure?.code.orEmpty()}")
        }
        if (materials != null && materials.authKeys != null && materials.method.isNotBlank()) {
            OttaiRegistry.saveMaterials(ctx, mac, materials)
            OttaiRegistry.saveV3Pending(ctx, mac, false)
            Log.i(TAG, "sensor ready firmware=${materials.deviceVersion} activeTime=${materials.activeTimeMs > 0}")
            return Result(true, "Found your sensor (firmware ${materials.deviceVersion}).", mac)
        }
        if (needsV3 && OttaiCloudClient.activeAuthSessionAvailable(ctx) &&
            !OttaiRegistry.loadLastValidatedDeviceVersion(ctx, mac).isNullOrBlank()
        ) {
            OttaiRegistry.saveV3Pending(ctx, mac, true)
            return Result(true, "Found your sensor. It uses the newer handshake: tap Start reading and keep the phone near it.", mac)
        }
        return Result(false, "Found sensor ${mac.takeLast(4)}, but Ottai didn't return its keys. Tap Share log and send it to me.")
    }

    /**
     * Blocking. Prepares a NEW sensor for GCM Reader to start: turns the code on the box (or the
     * sensor ID) into the sensor's ID, then gets its keys (or marks the V3 handshake). Starts
     * nothing; activation only happens after the user confirms in the app.
     */
    fun prepareNewSensor(ctx: Context, code: String): Result {
        if (!isSignedIn(ctx)) return Result(false, "Sign in to your Ottai account first.")
        val lookup = runCatching { OttaiCloudClient.resolveSetupSensorId(ctx, code) }.getOrNull()
        if (lookup?.failure?.isTokenInvalid == true) return expired(ctx)
        val mac = lookup?.sensorId?.let(OttaiConstants::canonicalSensorId)
            ?: return Result(false, "Couldn't find that code. Use the 12-character code on the sensor box.")
        val v = runCatching { OttaiCloudClient.validateForSetupWithResult(ctx, mac) }.getOrNull()
        if (v?.failure?.isTokenInvalid == true) return expired(ctx)
        val f = v?.failure
        if (v?.value == null && f != null) {
            Log.w(TAG, "new sensor validation failed: ${f.code} ${f.text}")
            return Result(false, when {
                f.code.equals(OttaiCloudClient.BIZ_OUT_OF_PRODUCE_TIME, true) -> "Ottai says this sensor is past its use-by date."
                f.code.equals("AppDevice_AlreadyUsed", true) -> "Ottai says this sensor has already been used."
                else -> "Ottai couldn't check this sensor: ${f.text}"
            })
        }
        OttaiRegistry.saveCurrentSensor(ctx, mac, OttaiConstants.macWithColons(mac))
        val mats = v?.value?.device?.takeIf { it.keyA.isNotBlank() }?.let { OttaiCloudClient.toMaterials(ctx, mac, it) }
        if (mats?.authKeys != null && mats.method.isNotBlank()) {
            OttaiRegistry.saveMaterials(ctx, mac, mats)
            OttaiRegistry.saveV3Pending(ctx, mac, false)
            return Result(true, "Sensor ${mac.takeLast(4)} is ready to start.", mac)
        }
        if (v?.value?.requiresV3Bind == true && OttaiCloudClient.activeAuthSessionAvailable(ctx)) {
            OttaiRegistry.saveV3Pending(ctx, mac, true)
            return Result(true, "Sensor ${mac.takeLast(4)} is ready to start (newer handshake).", mac)
        }
        return Result(false, "Ottai didn't return keys for this sensor. Tap Share log and send it to me.")
    }

    private fun expired(ctx: Context): Result {
        OttaiCloudClient.clearSession(ctx)
        return Result(false, "Your Ottai session expired. Please sign in again.")
    }
}

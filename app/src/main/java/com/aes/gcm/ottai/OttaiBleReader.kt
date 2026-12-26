// GCM Reader — Ottai driver
// OttaiBleReader.kt — read-only Bluetooth reader for an already-activated Ottai sensor.
//
// The connection sequence follows JugglucoNG's OttaiBleManager (GPL-3.0-or-later,
// https://github.com/ctqvva/JugglucoNG), cut down to reading only:
//
//   connect -> MTU 247 -> discover -> enable notify (history, live, cgm-info)
//   -> Auth V2: read device time (2a2b), read device param (86805092), read device sign
//      (785022c6, verified and logged), write app param (1756ef6e), write app sign (785022c6)
//   -> derive ECDH session key -> read command status (d78d0706): 3 = running
//   -> read live (2aa7) + live notifications every minute, history requests (ccecb015)
//
// Two extra paths, both following JugglucoNG:
//  * V3 key handshake: newer M8 firmware has no keys in the cloud until the phone relays the
//    sensor's auth challenge to Ottai (/cgmAuth/verify), writes Ottai's answer back, and then
//    calls bindV3, which returns the keys. The reader then reconnects with them.
//  * Activation, only when the user armed it for this sensor and the sensor reports status 0..2:
//    RTC -> maxActive (Ottai's own rated lifetime only, never extended) -> retain time -> start
//    command. This is irreversible: the 15-day clock starts.
// Never included: firmware updates, lifetime extension and cloud unbinding.

package com.aes.gcm.ottai

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.util.UUID

/** One decoded, accepted glucose sample. */
data class OttaiSample(val timeMs: Long, val mgdl: Double, val dataNo: Int)

@SuppressLint("MissingPermission")
class OttaiBleReader(
    context: Context,
    private val sensorId: String,
    private val address: String,
    initialMaterials: OttaiRegistry.DeviceMaterials?,
    private val onSamples: (List<OttaiSample>) -> Unit,
    private val onStatus: (String) -> Unit,
) : BluetoothGattCallback() {

    companion object {
        private const val TAG = "OttaiReader"
        private const val MTU = 247
        private const val RECORD_INTERVAL_MS = 60_000L
        private const val MGDL_PER_MMOL = 18.0
        private const val LIVE_POLL_MS = 60_000L
        private const val WATCHDOG_MS = 4 * 60_000L
        private const val RECONNECT_DELAY_MS = 10_000L
        private const val HISTORY_CHUNK = 270
        /** On first connect, backfill up to this many minutes of history. */
        private const val INITIAL_HISTORY_RECORDS = 12 * 60
        private const val PREFS = "ottai_reader"
        private const val DEFAULT_RATED_LIFETIME_MS = 15L * 24 * 3600 * 1000
        private const val DEFAULT_RETAIN_MS = OttaiConstants.DEFAULT_RETAIN_TIME_MS
        private val EMPTY_MATERIALS = OttaiRegistry.DeviceMaterials("", "", "", 0L, "", 0)

        /** Arm or disarm the one-time start of a new sensor. Only the user's confirm arms it. */
        fun armActivation(ctx: Context, sensorId: String, armed: Boolean) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("activate_$sensorId", armed).apply()
        }
        fun isActivationArmed(ctx: Context, sensorId: String) =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("activate_$sensorId", false)
    }

    private enum class Phase { IDLE, CONNECTING, DISCOVERING, NOTIFY, AUTH, STREAMING }

    private val app = context.applicationContext
    private val thread = HandlerThread("ottai-ble").also { it.start() }
    private val handler = Handler(thread.looper)
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile private var stopped = false
    private var gatt: BluetoothGatt? = null
    private var phase = Phase.IDLE
    private var notifyIndex = 0
    private var lastActivityMs = 0L
    private var connectAttempts = 0

    // Auth state
    private var deviceTime = ByteArray(0)
    private var deviceIndex = 0
    private var deviceParamTime = ByteArray(0)
    private var devicePubX = ByteArray(0)
    private var devicePubY = ByteArray(0)
    private var appPrivate: ECPrivateKey? = null
    private var appPubX = ByteArray(0)
    private var appPubY = ByteArray(0)
    private var appTime3 = ByteArray(0)
    private var appIndex = 0
    private var sessionKeyHex = ""
    private var materials: OttaiRegistry.DeviceMaterials = initialMaterials ?: EMPTY_MATERIALS
    private var authKeys = materials.authKeys
    /** True while this sensor still needs the server-mediated V3 handshake to get its keys. */
    private var v3Bootstrap = authKeys == null && OttaiRegistry.isV3Pending(app, sensorId)
    private var authDevHex = ""
    private var serverHost: ByteArray? = null
    private var serverFlag: ByteArray? = null

    // Activation
    private enum class Act { NONE, RTC, MAX_ACTIVE, RETAIN, COMMAND, CONFIRM }
    private var act = Act.NONE
    private var activationAttempted = false
    private val macBytes = runCatching { OttaiCrypto.hexToBytes(OttaiConstants.canonicalSensorId(sensorId)) }.getOrDefault(ByteArray(0))

    // Stream state
    private var commandStatus = -1
    private var learnedRecordSize = prefs.getInt("record_size_$sensorId", 0)
    private var lastDataNo = prefs.getInt("last_data_no_$sensorId", -1)
    /** Wall-clock time of dataNo 0, learned from the first live sample. */
    private var streamStartMs = prefs.getLong("stream_start_$sensorId", 0L)
    private var historyNext = -1
    private var historyEnd = -1

    private val notifyOrder = listOf(
        OttaiConstants.SERVICE_CGM to OttaiConstants.CHAR_GLUCOSE_HISTORY,
        OttaiConstants.SERVICE_CGM to OttaiConstants.CHAR_GLUCOSE_LIVE,
        OttaiConstants.SERVICE_DEVICE_INFO to OttaiConstants.CHAR_CGM_INFO_NOTIFY,
    )

    // ---- lifecycle ----

    fun start() = handler.post {
        stopped = false
        if ((authKeys == null || materials.method.isBlank()) && !v3Bootstrap) {
            onStatus("Sensor keys are missing. Sign in and tap Find my sensor again.")
            return@post
        }
        connect()
        handler.postDelayed(watchdog, WATCHDOG_MS)
    }

    fun stop() {
        stopped = true
        handler.post {
            handler.removeCallbacksAndMessages(null)
            closeGatt()
            phase = Phase.IDLE
            onStatus("Stopped")
            thread.quitSafely()
        }
    }

    private val watchdog = object : Runnable {
        override fun run() {
            if (stopped) return
            val idle = System.currentTimeMillis() - lastActivityMs
            if (phase != Phase.IDLE && idle > WATCHDOG_MS) {
                Log.w(TAG, "no sensor activity for ${idle / 1000}s in $phase; reconnecting")
                restart("watchdog")
            }
            handler.postDelayed(this, WATCHDOG_MS)
        }
    }

    private val livePoll = object : Runnable {
        override fun run() {
            if (stopped || phase != Phase.STREAMING) return
            readChar(OttaiConstants.SERVICE_CGM, OttaiConstants.CHAR_GLUCOSE_LIVE)
            handler.postDelayed(this, LIVE_POLL_MS)
        }
    }

    private fun connect() {
        if (stopped) return
        val adapter = (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onStatus("Bluetooth is off")
            handler.postDelayed({ connect() }, RECONNECT_DELAY_MS)
            return
        }
        if (!BluetoothAdapter.checkBluetoothAddress(address)) {
            onStatus("Invalid sensor address")
            return
        }
        val device: BluetoothDevice = adapter.getRemoteDevice(address)
        connectAttempts++
        // First tries connect directly; later ones let Android connect whenever the sensor
        // advertises, which survives the phone sleeping and the sensor going out of range.
        val auto = connectAttempts > 2
        phase = Phase.CONNECTING
        lastActivityMs = System.currentTimeMillis()
        onStatus(if (auto) "Waiting for the sensor…" else "Connecting to the sensor…")
        Log.i(TAG, "connect attempt=$connectAttempts auto=$auto")
        gatt = if (Build.VERSION.SDK_INT >= 23) {
            device.connectGatt(app, auto, this, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(app, auto, this)
        }
    }

    private fun closeGatt() {
        handler.removeCallbacks(livePoll)
        gatt?.let { runCatching { it.disconnect() }; runCatching { it.close() } }
        gatt = null
        sessionKeyHex = ""
        commandStatus = -1
    }

    private fun restart(reason: String) {
        Log.i(TAG, "restart: $reason")
        closeGatt()
        phase = Phase.IDLE
        if (!stopped) handler.postDelayed({ connect() }, RECONNECT_DELAY_MS)
    }

    // ---- GATT callbacks (posted onto our thread) ----

    override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
        handler.post {
            if (g !== gatt) return@post
            lastActivityMs = System.currentTimeMillis()
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.i(TAG, "connected status=$status")
                    connectAttempts = 0
                    phase = Phase.DISCOVERING
                    onStatus("Connected, securing the link…")
                    runCatching { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
                    val mtuStarted = runCatching { g.requestMtu(MTU) }.getOrDefault(false)
                    // Discover after the MTU settles; fall back if no MTU callback comes.
                    handler.postDelayed({ discover(g) }, if (mtuStarted) 2_500L else 300L)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.i(TAG, "disconnected status=$status phase=$phase")
                    onStatus("Sensor disconnected, retrying…")
                    restart("disconnected status=$status")
                }
            }
        }
    }

    override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
        handler.post {
            Log.i(TAG, "mtu=$mtu status=$status")
            handler.postDelayed({ discover(g) }, 600L)
        }
    }

    private var discoveryStarted = false

    private fun discover(g: BluetoothGatt) {
        if (g !== gatt || phase != Phase.DISCOVERING || discoveryStarted) return
        discoveryStarted = true
        val ok = runCatching { g.discoverServices() }.getOrDefault(false)
        Log.i(TAG, "discoverServices started=$ok")
        if (!ok) restart("discover not started")
    }

    override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
        handler.post {
            if (g !== gatt) return@post
            discoveryStarted = false
            lastActivityMs = System.currentTimeMillis()
            if (status != BluetoothGatt.GATT_SUCCESS ||
                g.getService(OttaiConstants.SERVICE_CGM) == null ||
                g.getService(OttaiConstants.SERVICE_AUTH) == null ||
                g.getService(OttaiConstants.SERVICE_DEVICE_INFO) == null
            ) {
                Log.w(TAG, "services missing status=$status")
                restart("services missing")
                return@post
            }
            phase = Phase.NOTIFY
            notifyIndex = 0
            enableNextNotify()
        }
    }

    private fun enableNextNotify() {
        val g = gatt ?: return
        if (notifyIndex >= notifyOrder.size) {
            startAuth()
            return
        }
        val (svc, chr) = notifyOrder[notifyIndex]
        val ch = g.getService(svc)?.getCharacteristic(chr)
        val cccd = ch?.getDescriptor(OttaiConstants.CCCD)
        if (ch == null || cccd == null) {
            notifyIndex++
            enableNextNotify()
            return
        }
        g.setCharacteristicNotification(ch, true)
        val ok = if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run { cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(cccd) }
        }
        if (!ok) {
            notifyIndex++
            handler.postDelayed({ enableNextNotify() }, 200L)
        }
    }

    override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
        handler.post {
            if (g !== gatt || phase != Phase.NOTIFY) return@post
            lastActivityMs = System.currentTimeMillis()
            notifyIndex++
            enableNextNotify()
        }
    }

    // ---- Auth V2 ----

    private fun startAuth() {
        phase = Phase.AUTH
        readChar(OttaiConstants.SERVICE_DEVICE_INFO, OttaiConstants.CHAR_CURRENT_TIME)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
        val v = ch.value?.copyOf() ?: ByteArray(0)
        handler.post { handleRead(g, ch.uuid, v, status) }
    }

    override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
        val v = value.copyOf()
        handler.post { handleRead(g, ch.uuid, v, status) }
    }

    private fun handleRead(g: BluetoothGatt, uuid: UUID, value: ByteArray, status: Int) {
        if (g !== gatt) return
        lastActivityMs = System.currentTimeMillis()
        if (status != BluetoothGatt.GATT_SUCCESS) {
            Log.w(TAG, "read failed ${uuid.toString().take(8)} status=$status phase=$phase")
            if (phase == Phase.AUTH) restart("auth read failed")
            return
        }
        when (uuid) {
            OttaiConstants.CHAR_CURRENT_TIME -> {
                deviceTime = value
                readChar(OttaiConstants.SERVICE_AUTH, OttaiConstants.CHAR_AUTH_DEVICE_PARAM)
            }
            OttaiConstants.CHAR_AUTH_DEVICE_PARAM -> {
                // [0]=index, [1..3]=time, [4..35]=pubX, [36..67]=pubY
                if (value.size < 68) {
                    Log.w(TAG, "device param short len=${value.size}")
                    restart("device param short")
                    return
                }
                authDevHex = OttaiCrypto.bytesToHex(value)
                deviceIndex = value[0].toInt() and 0xFF
                deviceParamTime = value.copyOfRange(1, 4)
                devicePubX = value.copyOfRange(4, 36)
                devicePubY = value.copyOfRange(36, 68)
                readChar(OttaiConstants.SERVICE_AUTH, OttaiConstants.CHAR_AUTH_SIGN)
            }
            OttaiConstants.CHAR_AUTH_SIGN -> {
                if (v3Bootstrap && authKeys == null) {
                    startV3Verify(OttaiCrypto.bytesToHex(value))
                    return
                }
                val keys = authKeys ?: return
                val verified = deviceIndex in keys.indices && OttaiBleAuth.verifyDeviceSign(
                    value, OttaiCrypto.bytesToHex(keys[deviceIndex]), OttaiCrypto.bytesToHex(macBytes),
                    devicePubX, devicePubY, deviceParamTime,
                )
                // Upstream notes the polarity is unreliable on some firmware: log, don't fail.
                Log.i(TAG, "device sign verified=$verified")
                writeAppParam()
            }
            OttaiConstants.CHAR_COMMAND -> {
                commandStatus = if (value.isNotEmpty()) value[0].toInt() and 0xFF else -1
                Log.i(TAG, "command status=$commandStatus")
                when {
                    commandStatus == 3 -> {
                        if (act == Act.CONFIRM || isActivationArmed(app, sensorId)) {
                            act = Act.NONE
                            armActivation(app, sensorId, false)
                            prefs.edit().putLong("activated_at_$sensorId", System.currentTimeMillis()).apply()
                            Log.i(TAG, "activation confirmed (status 3)")
                            onStatus("Sensor started. Readings begin after a short warm-up.")
                        }
                        startStreaming()
                    }
                    commandStatus in 0..2 && act == Act.CONFIRM -> {
                        // The command was accepted but the sensor hasn't switched yet; check again.
                        handler.postDelayed({ readChar(OttaiConstants.SERVICE_CGM, OttaiConstants.CHAR_COMMAND) }, 5_000L)
                    }
                    commandStatus in 0..2 && isActivationArmed(app, sensorId) && !activationAttempted -> startActivation()
                    commandStatus in 0..2 -> onStatus("This sensor hasn't been started yet. Tap Start new sensor, or start it in the Ottai app.")
                    commandStatus >= 4 -> onStatus("This sensor has ended. Apply a new one and start it in the Ottai app.")
                    else -> onStatus("Sensor gave an unknown status ($commandStatus)")
                }
            }
            OttaiConstants.CHAR_GLUCOSE_LIVE -> handlePayload(value, live = true)
            OttaiConstants.CHAR_CGM_INFO_NOTIFY -> Unit
        }
    }

    private fun writeAppParam() {
        val keys = authKeys ?: return
        val kp = OttaiBleAuth.generateKeyPair()
        appPrivate = kp.private as ECPrivateKey
        val (x, y) = OttaiBleAuth.publicCoords(kp.public as ECPublicKey)
        appPubX = x
        appPubY = y
        appTime3 = OttaiBleAuth.appTime3(deviceTime)
        appIndex = keys.indices.random()
        val param = OttaiBleAuth.appAuthParameter(appIndex, appTime3, appPubX, appPubY)
        writeChar(OttaiConstants.SERVICE_AUTH, OttaiConstants.CHAR_AUTH_APP_PARAM, param)
    }

    override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
        val uuid = ch.uuid
        handler.post { handleWrite(g, uuid, status) }
    }

    private fun handleWrite(g: BluetoothGatt, uuid: UUID, status: Int) {
        if (g !== gatt) return
        lastActivityMs = System.currentTimeMillis()
        if (status != BluetoothGatt.GATT_SUCCESS) {
            Log.w(TAG, "write failed ${uuid.toString().take(8)} status=$status phase=$phase")
            if (phase == Phase.AUTH) {
                onStatus("The sensor refused the secure handshake. Is the Ottai app still connected to it?")
                restart("auth write failed")
            } else if (act != Act.NONE) {
                failActivation("sensor refused the $act write (status=$status)")
            }
            return
        }
        when {
            phase == Phase.AUTH && uuid == OttaiConstants.CHAR_AUTH_APP_PARAM && serverFlag != null -> {
                writeChar(OttaiConstants.SERVICE_AUTH, OttaiConstants.CHAR_AUTH_SIGN, serverFlag!!)
            }
            phase == Phase.AUTH && uuid == OttaiConstants.CHAR_AUTH_SIGN && serverFlag != null -> {
                serverHost = null
                serverFlag = null
                Log.i(TAG, "V3 server handshake accepted by sensor; fetching keys")
                onStatus("Handshake done, getting the sensor's keys from Ottai…")
                fetchV3Keys()
            }
            act != Act.NONE && act != Act.CONFIRM -> advanceActivation()
            phase == Phase.AUTH && uuid == OttaiConstants.CHAR_AUTH_APP_PARAM -> {
                val keys = authKeys ?: return
                val sign = OttaiBleAuth.authSignHex(
                    OttaiCrypto.bytesToHex(keys[appIndex]), OttaiCrypto.bytesToHex(macBytes), appPubX, appPubY, appTime3,
                )
                writeChar(OttaiConstants.SERVICE_AUTH, OttaiConstants.CHAR_AUTH_SIGN, sign)
            }
            phase == Phase.AUTH && uuid == OttaiConstants.CHAR_AUTH_SIGN -> {
                val priv = appPrivate ?: return
                sessionKeyHex = OttaiBleAuth.deriveSessionKey(
                    OttaiCrypto.bytesToHex(devicePubX), OttaiCrypto.bytesToHex(devicePubY), priv,
                ).orEmpty()
                // Length only: the key decrypts every reading and must never reach the log.
                Log.i(TAG, "session key len=${sessionKeyHex.length}")
                if (sessionKeyHex.isBlank()) {
                    // About 1 handshake in 512 yields no usable key; a fresh handshake fixes it.
                    restart("no session key")
                    return
                }
                phase = Phase.STREAMING
                onStatus("Connected")
                readChar(OttaiConstants.SERVICE_CGM, OttaiConstants.CHAR_COMMAND)
            }
            uuid == OttaiConstants.CHAR_HISTORY_REQUEST -> Log.i(TAG, "history request accepted")
        }
    }

    // ---- streaming ----

    private fun startStreaming() {
        handler.postDelayed({ readChar(OttaiConstants.SERVICE_CGM, OttaiConstants.CHAR_GLUCOSE_LIVE) }, 500L)
        handler.removeCallbacks(livePoll)
        handler.postDelayed(livePoll, LIVE_POLL_MS)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
        val v = ch.value?.copyOf() ?: return
        val uuid = ch.uuid
        handler.post { handleNotify(g, uuid, v) }
    }

    override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
        val v = value.copyOf()
        val uuid = ch.uuid
        handler.post { handleNotify(g, uuid, v) }
    }

    private fun handleNotify(g: BluetoothGatt, uuid: UUID, value: ByteArray) {
        if (g !== gatt) return
        lastActivityMs = System.currentTimeMillis()
        when (uuid) {
            OttaiConstants.CHAR_GLUCOSE_LIVE -> handlePayload(value, live = true)
            OttaiConstants.CHAR_GLUCOSE_HISTORY -> handlePayload(value, live = false)
        }
    }

    private fun handlePayload(cipher: ByteArray, live: Boolean) {
        if (sessionKeyHex.isBlank() || commandStatus != 3) return
        val payload = OttaiCrypto.decryptPayload(cipher, sessionKeyHex)
        if (payload == null) {
            Log.w(TAG, "decrypt failed live=$live len=${cipher.size}")
            return
        }
        (OttaiParser.contentRecordSize(payload)
            ?: if (learnedRecordSize == 0) OttaiParser.decisiveRecordSize(payload, materials.deviceVersion) else null)
            ?.takeIf { it != learnedRecordSize }
            ?.let {
                learnedRecordSize = it
                prefs.edit().putInt("record_size_$sensorId", it).apply()
                Log.i(TAG, "record size learned=$it")
            }
        val records = OttaiParser.frameRecords(payload, materials.deviceVersion, learnedRecordSize.takeIf { it > 0 })
        if (records.isEmpty()) {
            Log.w(TAG, "no records live=$live payloadLen=${payload.size}")
            if (!live) continueHistory()
            return
        }
        val readings = (if (live) listOf(records.last()) else records).map {
            OttaiParser.toReading(it, materials.method, materials.coefficients, materials.activeTimeMs)
        }
        if (!live && OttaiOutputFilter.isMisframedFrame(readings)) {
            Log.w(TAG, "history frame misframed (${readings.size} records); skipped")
            continueHistory()
            return
        }
        val now = System.currentTimeMillis()
        val accepted = ArrayList<OttaiSample>()
        for (r in readings) {
            val mmol = r.adjustGlucose.toFloat()
            val reject = OttaiOutputFilter.hardRejectReason(r.record, mmol)
            if (reject != null) {
                Log.i(TAG, "reject dataNo=${r.record.dataNo} $reject")
                continue
            }
            val sampleMs = sampleTime(r, live, now)
            if (sampleMs <= 0L || sampleMs > now + 2 * 60_000L) continue
            if (OttaiConstants.isWithinWarmup(materials.activeTimeMs, sampleMs)) continue
            if (OttaiConstants.isWithinWarmup(prefs.getLong("activated_at_$sensorId", 0L), sampleMs)) continue
            accepted += OttaiSample(sampleMs, mmol * MGDL_PER_MMOL, r.record.dataNo)
        }
        if (accepted.isNotEmpty()) {
            val newest = accepted.maxOf { it.dataNo }
            val previous = lastDataNo
            if (newest > lastDataNo) {
                lastDataNo = newest
                prefs.edit().putInt("last_data_no_$sensorId", newest).apply()
            }
            Log.i(TAG, "${if (live) "live" else "history"} accepted=${accepted.size} newest=$newest")
            onSamples(accepted)
            if (live) maybeRequestGap(previous, newest)
        }
        if (!live) continueHistory()
    }

    /**
     * When a sample was taken. dataNo counts minutes since the sensor started, so once one live
     * sample anchors dataNo to the wall clock, every history record can be dated from it.
     */
    private fun sampleTime(r: OttaiReading, live: Boolean, now: Long): Long {
        if (live) {
            // The monitor time (activeTime + runtime) is right when it agrees with the clock.
            val monitor = r.monitorTimeMs
            val t = if (monitor > 0L && kotlin.math.abs(now - monitor) < 5 * 60_000L) monitor else now
            val start = t - r.record.dataNo * RECORD_INTERVAL_MS
            if (streamStartMs == 0L || kotlin.math.abs(start - streamStartMs) > 3 * 60_000L) {
                streamStartMs = start
                prefs.edit().putLong("stream_start_$sensorId", start).apply()
            }
            return t
        }
        if (streamStartMs > 0L) return streamStartMs + r.record.dataNo * RECORD_INTERVAL_MS
        return r.monitorTimeMs
    }

    /** Ask for the records between the last one we stored and this live one, or recent history on first run. */
    private fun maybeRequestGap(previous: Int, live: Int) {
        if (historyNext >= 0) return // a backfill is already running
        val start = if (previous < 0) (live - INITIAL_HISTORY_RECORDS).coerceAtLeast(0) else previous + 1
        val end = live // exclusive
        if (end - start <= 0) return
        historyNext = start
        historyEnd = end
        Log.i(TAG, "backfill start=$start end=$end")
        handler.postDelayed({ requestNextHistoryChunk() }, 1_500L)
    }

    private fun requestNextHistoryChunk() {
        if (phase != Phase.STREAMING || historyNext < 0 || historyNext >= historyEnd) {
            historyNext = -1
            return
        }
        val count = (historyEnd - historyNext).coerceAtMost(HISTORY_CHUNK)
        val payload = byteArrayOf(
            (historyNext and 0xFF).toByte(), ((historyNext shr 8) and 0xFF).toByte(),
            (count and 0xFF).toByte(), ((count shr 8) and 0xFF).toByte(),
        )
        historyNext += count
        if (!writeChar(OttaiConstants.SERVICE_CGM, OttaiConstants.CHAR_HISTORY_REQUEST, payload)) {
            historyNext = -1
        }
    }

    /** History arrives in several notifications per request; move on once they stop for a moment. */
    private val historyIdle = Runnable { requestNextHistoryChunk() }

    private fun continueHistory() {
        handler.removeCallbacks(historyIdle)
        if (historyNext >= 0) handler.postDelayed(historyIdle, 2_000L)
    }

    // ---- V3 server-mediated handshake (newer M8 firmware) ----

    private fun startV3Verify(authFlagHex: String) {
        if (authFlagHex.all { it == '0' }) {
            onStatus("The sensor sent an empty challenge. It may not be ready; retrying…")
            restart("v3 zero authFlag")
            return
        }
        onStatus("Running the newer handshake with Ottai…")
        val dev = authDevHex
        Thread {
            val m = runCatching { OttaiCloudClient.cgmAuthVerify(app, sensorId, dev, authFlagHex) }.getOrNull()
            handler.post {
                if (phase != Phase.AUTH) return@post
                val host = m?.authHost?.let { runCatching { OttaiCrypto.hexToBytes(it) }.getOrNull() }
                val flag = m?.authFlag?.let { runCatching { OttaiCrypto.hexToBytes(it) }.getOrNull() }
                if (host == null || flag == null || host.isEmpty() || flag.isEmpty()) {
                    val why = OttaiCloudClient.lastFailure?.text.orEmpty()
                    Log.w(TAG, "cgmAuth/verify gave no material: $why")
                    onStatus("Ottai didn't complete the handshake${if (why.isBlank()) "" else ": $why"}. Tap Share log.")
                    stopped = true
                    closeGatt()
                    return@post
                }
                serverHost = host
                serverFlag = flag
                writeChar(OttaiConstants.SERVICE_AUTH, OttaiConstants.CHAR_AUTH_APP_PARAM, host)
            }
        }.also { it.isDaemon = true }.start()
    }

    private fun fetchV3Keys() {
        val version = OttaiRegistry.loadLastValidatedDeviceVersion(app, sensorId)
        if (version.isNullOrBlank()) {
            onStatus("Missing sensor version; tap Find my sensor again.")
            return
        }
        Thread {
            val resp = runCatching { OttaiCloudClient.bindV3(app, sensorId, version) }.getOrNull()
            val mats = resp?.takeIf { it.keyA.isNotBlank() }?.let { OttaiCloudClient.toMaterials(app, sensorId, it) }
            handler.post {
                if (mats?.authKeys == null || mats.method.isBlank()) {
                    val f = OttaiCloudClient.lastFailure
                    Log.w(TAG, "bindV3 gave no keys: ${f?.code} ${f?.text}")
                    onStatus(
                        if (f?.code.equals(OttaiCloudClient.BIZ_ALREADY_BINDING, true))
                            "Your Ottai account still has an older sensor linked. End it in the Ottai app, then try again."
                        else "Ottai didn't return the sensor's keys${f?.text?.let { ": $it" } ?: ""}. Tap Share log."
                    )
                    stopped = true
                    closeGatt()
                    return@post
                }
                OttaiRegistry.saveMaterials(app, sensorId, mats)
                OttaiRegistry.saveV3Pending(app, sensorId, false)
                materials = mats
                authKeys = mats.authKeys
                v3Bootstrap = false
                Log.i(TAG, "V3 keys saved; reconnecting with them")
                onStatus("Got the keys, reconnecting…")
                restart("v3 keys ready")
            }
        }.also { it.isDaemon = true }.start()
    }

    // ---- activation (irreversible: only when the user armed it) ----

    private fun startActivation() {
        activationAttempted = true
        Log.i(TAG, "starting activation")
        onStatus("Starting the sensor… keep the phone next to it.")
        act = Act.RTC
        val secs = (System.currentTimeMillis() / 1000L).toInt()
        if (!writeChar(OttaiConstants.SERVICE_DEVICE_INFO, OttaiConstants.CHAR_CURRENT_TIME, OttaiBleAuth.intToBytesLE(secs))) {
            failActivation("clock characteristic missing")
        }
    }

    private fun advanceActivation() {
        when (act) {
            Act.RTC -> {
                act = Act.MAX_ACTIVE
                val lifetime = materials.activeExpireTimeMs.takeIf { it in (10L * 86_400_000L)..(16L * 86_400_000L) }
                    ?: DEFAULT_RATED_LIFETIME_MS
                val payload = OttaiCrypto.encryptPayload(longLE(lifetime / 1000L), sessionKeyHex)
                if (payload == null) return failActivation("lifetime encryption failed")
                Log.i(TAG, "activation lifetime=${lifetime / 86_400_000L}d")
                if (!writeChar(OttaiConstants.SERVICE_DEVICE_INFO, OttaiConstants.CHAR_MAX_ACTIVE_TIME, payload)) {
                    advanceActivation() // some firmware has no lifetime characteristic
                }
            }
            Act.MAX_ACTIVE -> {
                act = Act.RETAIN
                val retain = materials.retainTimeMs.takeIf { it > 0L } ?: DEFAULT_RETAIN_MS
                if (!writeChar(OttaiConstants.SERVICE_DESTRUCTIVE, OttaiConstants.CHAR_DESTRUCTIVE, longLE(retain / 1000L) + byteArrayOf(0x04))) {
                    failActivation("retain characteristic missing")
                }
            }
            Act.RETAIN -> {
                act = Act.COMMAND
                val cmd = OttaiCrypto.encryptActivateCmd(byteArrayOf(OttaiConstants.ACTIVATE_CMD), sessionKeyHex)
                    ?: return failActivation("command encryption failed")
                if (!writeChar(OttaiConstants.SERVICE_CGM, OttaiConstants.CHAR_COMMAND, cmd)) failActivation("command characteristic missing")
            }
            Act.COMMAND -> {
                act = Act.CONFIRM
                Log.i(TAG, "activation command accepted; confirming")
                handler.postDelayed({ readChar(OttaiConstants.SERVICE_CGM, OttaiConstants.CHAR_COMMAND) }, 3_000L)
            }
            else -> Unit
        }
    }

    private fun failActivation(reason: String) {
        Log.e(TAG, "activation failed: $reason")
        act = Act.NONE
        onStatus("Couldn't start the sensor ($reason). Try again, or start it in the Ottai app.")
    }

    private fun longLE(v: Long) = ByteArray(8) { ((v ushr (it * 8)) and 0xFF).toByte() }

    // ---- GATT helpers ----

    private fun readChar(service: UUID, chr: UUID): Boolean {
        val g = gatt ?: return false
        val ch = g.getService(service)?.getCharacteristic(chr) ?: return false
        val ok = runCatching { g.readCharacteristic(ch) }.getOrDefault(false)
        if (!ok) {
            // Another GATT operation is still in flight; try once more shortly.
            handler.postDelayed({ gatt?.getService(service)?.getCharacteristic(chr)?.let { gatt?.readCharacteristic(it) } }, 400L)
        }
        return ok
    }

    private fun writeChar(service: UUID, chr: UUID, value: ByteArray): Boolean {
        val g = gatt ?: return false
        val ch = g.getService(service)?.getCharacteristic(chr) ?: return false
        val type = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        return if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(ch, value, type) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                ch.writeType = type
                ch.value = value
                g.writeCharacteristic(ch)
            }
        }
    }
}

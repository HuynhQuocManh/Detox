package com.example.data

import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.admin.DeviceOwnerLockManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DeviceControlState(
    val isWifiEnabled: Boolean = false,
    val isWifiConnected: Boolean = false,
    val hasCellularRadio: Boolean = true,
    val isMobileDataEnabled: Boolean = false,
    val isMobileDataConnected: Boolean = false,
    val isBluetoothEnabled: Boolean = false,
    val hasFlashlight: Boolean = false,
    val isFlashlightOn: Boolean = false,
    val ringerMode: Int = AudioManager.RINGER_MODE_NORMAL,
    val mediaVolume: Int = 5,
    val maxMediaVolume: Int = 15,
    val batteryLevel: Int = 100,
    val isCharging: Boolean = false,
    val appBrightness: Float = 0.75f,
    val hasCustomBrightness: Boolean = false
)

sealed interface ToggleResult {
    data class Success(val enabled: Boolean) : ToggleResult
    data object NeedsBluetoothPermission : ToggleResult
    data object NeedsConnectivityPanel : ToggleResult
    data class FallbackOpened(val message: String? = null) : ToggleResult
    data class Failed(val message: String) : ToggleResult
}

class DeviceControlRepository(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    private val telephonyManager =
        context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    private val hasTelephonyFeature: Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) ||
            (telephonyManager?.phoneType ?: TelephonyManager.PHONE_TYPE_NONE) != TelephonyManager.PHONE_TYPE_NONE

    private val torchCameraId: String? = findTorchCameraId()
    private val _state = MutableStateFlow(
        DeviceControlState(
            hasCellularRadio = hasTelephonyFeature,
            hasFlashlight = torchCameraId != null
        )
    )
    val state: StateFlow<DeviceControlState> = _state.asStateFlow()

    private val radioStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            refresh()
        }
    }

    private val mobileDataObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refresh()
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refresh()
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refresh()
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchCameraId) {
                _state.update { it.copy(isFlashlightOn = enabled) }
            }
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (cameraId == torchCameraId) {
                _state.update { it.copy(isFlashlightOn = false) }
            }
        }
    }

    init {
        if (torchCameraId != null) {
            runCatching {
                cameraManager?.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper()))
            }
        }
        val radioFilter = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                radioStateReceiver,
                radioFilter,
                ContextCompat.RECEIVER_EXPORTED
            )
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                Settings.Global.getUriFor("mobile_data"),
                true,
                mobileDataObserver
            )
        }
        runCatching {
            connectivityManager?.registerDefaultNetworkCallback(networkCallback)
        }
        refresh()
    }

    fun cleanup() {
        runCatching { cameraManager?.unregisterTorchCallback(torchCallback) }
        runCatching { context.unregisterReceiver(radioStateReceiver) }
        runCatching { context.contentResolver.unregisterContentObserver(mobileDataObserver) }
        runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
    }

    fun refresh() {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val wifiEnabled = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
        val activeNetwork = runCatching { connectivityManager?.activeNetwork }.getOrNull()
        val activeCaps = runCatching { connectivityManager?.getNetworkCapabilities(activeNetwork) }.getOrNull()
        val wifiConnected = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val mobileConnected = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val mobileEnabled = readMobileDataEnabled(fallbackConnected = mobileConnected)

        val btEnabled = runCatching {
            bluetoothManager?.adapter?.isEnabled == true
        }.getOrDefault(false)

        val ringer = runCatching {
            audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        }.getOrDefault(AudioManager.RINGER_MODE_NORMAL)

        val mediaVol = runCatching {
            audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 5
        }.getOrDefault(5)

        val maxMediaVol = runCatching {
            (audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1)
        }.getOrDefault(15)

        val systemBrightnessFraction = runCatching {
            val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 190)
            (raw / 255f).coerceIn(0.08f, 1.0f)
        }.getOrDefault(0.75f)

        _state.update { current ->
            current.copy(
                isWifiEnabled = wifiEnabled,
                isWifiConnected = wifiConnected,
                hasCellularRadio = hasTelephonyFeature,
                isMobileDataEnabled = mobileEnabled,
                isMobileDataConnected = mobileConnected,
                isBluetoothEnabled = btEnabled,
                hasFlashlight = torchCameraId != null,
                ringerMode = ringer,
                mediaVolume = mediaVol,
                maxMediaVolume = maxMediaVol,
                batteryLevel = batteryPct,
                isCharging = charging,
                appBrightness = if (current.hasCustomBrightness) current.appBrightness else systemBrightnessFraction
            )
        }
    }

    fun toggleWifi(isDetoxActive: Boolean): ToggleResult {
        val manager = wifiManager ?: return ToggleResult.Failed("Thiết bị không hỗ trợ Wi-Fi")
        val targetState = !runCatching { manager.isWifiEnabled }.getOrDefault(_state.value.isWifiEnabled)

        @Suppress("DEPRECATION")
        val toggledDirectly = runCatching { manager.setWifiEnabled(targetState) }.getOrDefault(false)
        if (toggledDirectly) {
            _state.update {
                it.copy(
                    isWifiEnabled = targetState,
                    isWifiConnected = if (!targetState) false else it.isWifiConnected
                )
            }
            return ToggleResult.Success(targetState)
        }

        // On Android 10+ without Device Owner, direct setWifiEnabled is restricted by OS.
        if (!isDetoxActive && openInternetPanel()) {
            return ToggleResult.FallbackOpened()
        }
        return ToggleResult.Failed(
            if (!DeviceOwnerLockManager.isDeviceOwner(context)) {
                "Cần kích hoạt Device Owner để bật/tắt Wi-Fi trực tiếp trong lúc khóa"
            } else {
                "Không thể thay đổi trạng thái Wi-Fi lúc này"
            }
        )
    }

    fun toggleMobileData(isDetoxActive: Boolean): ToggleResult {
        if (!hasTelephonyFeature) {
            return ToggleResult.Failed("Thiết bị không hỗ trợ mạng di động")
        }
        val targetState = !readMobileDataEnabled(fallbackConnected = _state.value.isMobileDataConnected)
        val directResult = runCatching {
            val baseTm = telephonyManager ?: return@runCatching false
            val tm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val activeSubId = SubscriptionManager.getActiveDataSubscriptionId()
                if (activeSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                    baseTm.createForSubscriptionId(activeSubId)
                } else {
                    baseTm
                }
            } else {
                baseTm
            }
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    @Suppress("MissingPermission")
                    tm.setDataEnabledForReason(TelephonyManager.DATA_ENABLED_REASON_USER, targetState)
                    true
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> {
                    @Suppress("DEPRECATION", "MissingPermission")
                    tm.setDataEnabled(targetState)
                    true
                }
                else -> false
            }
        }.getOrDefault(false)

        if (directResult) {
            _state.update {
                it.copy(
                    isMobileDataEnabled = targetState,
                    isMobileDataConnected = if (!targetState) false else it.isMobileDataConnected
                )
            }
            return ToggleResult.Success(targetState)
        }

        // Standard Android 10+ requires user interaction in Connectivity Panel to flip mobile data;
        // allow opening the floating Connectivity Panel even while Detox lock is active.
        if (!isDetoxActive) {
            return if (openMobileDataPanel()) {
                ToggleResult.FallbackOpened()
            } else {
                ToggleResult.Failed("Không thể mở bảng cài đặt Dữ liệu di động")
            }
        }
        return ToggleResult.NeedsConnectivityPanel
    }

    private fun readMobileDataEnabled(fallbackConnected: Boolean): Boolean {
        val globalSetting = runCatching {
            Settings.Global.getInt(context.contentResolver, "mobile_data", -1)
        }.getOrDefault(-1)
        if (globalSetting == 1) return true
        if (globalSetting == 0) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val tmEnabled = runCatching {
                @Suppress("DEPRECATION", "MissingPermission")
                telephonyManager?.isDataEnabled
            }.getOrNull()
            if (tmEnabled != null) return tmEnabled
        }
        return fallbackConnected
    }

    fun openMobileDataPanel(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (startSafeIntent(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))) {
                return true
            }
        }
        return startSafeIntent(Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)) ||
            startSafeIntent(Intent(Settings.ACTION_WIRELESS_SETTINGS))
    }

    fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun toggleBluetooth(isDetoxActive: Boolean): ToggleResult {
        val adapter = bluetoothManager?.adapter
            ?: return ToggleResult.Failed("Thiết bị không hỗ trợ Bluetooth")

        if (!hasBluetoothConnectPermission()) {
            DeviceOwnerLockManager.ensureBluetoothPermissionGrantedIfOwner(context)
        }
        if (!hasBluetoothConnectPermission()) {
            return ToggleResult.NeedsBluetoothPermission
        }

        val targetState = !runCatching { adapter.isEnabled }.getOrDefault(_state.value.isBluetoothEnabled)

        @Suppress("DEPRECATION")
        val toggledDirectly = runCatching {
            if (targetState) adapter.enable() else adapter.disable()
        }.getOrDefault(false)

        if (toggledDirectly) {
            _state.update { it.copy(isBluetoothEnabled = targetState) }
            return ToggleResult.Success(targetState)
        }

        if (!isDetoxActive && openBluetoothSettings()) {
            return ToggleResult.FallbackOpened()
        }
        return ToggleResult.Failed(
            if (!DeviceOwnerLockManager.isDeviceOwner(context)) {
                "Cần kích hoạt Device Owner để bật/tắt Bluetooth trực tiếp trong lúc khóa"
            } else {
                "Không thể thay đổi trạng thái Bluetooth lúc này"
            }
        )
    }

    fun toggleFlashlight(): String? {
        val camId = torchCameraId ?: return "Thiết bị không có đèn pin"
        val targetState = !_state.value.isFlashlightOn
        return runCatching {
            cameraManager?.setTorchMode(camId, targetState)
            _state.update { it.copy(isFlashlightOn = targetState) }
            null
        }.getOrElse {
            "Không thể điều khiển đèn pin lúc này"
        }
    }

    fun cycleRingerMode(): String? {
        val manager = audioManager ?: return "Không thể thay đổi chế độ âm thanh"
        val hasDndAccess = notificationManager?.isNotificationPolicyAccessGranted == true
        val nextMode = when (manager.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> {
                if (hasDndAccess) AudioManager.RINGER_MODE_SILENT
                else AudioManager.RINGER_MODE_NORMAL
            }
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        return runCatching {
            manager.ringerMode = nextMode
            _state.update { it.copy(ringerMode = manager.ringerMode) }
            null
        }.getOrElse {
            openSoundSettings()
            "Mở cài đặt âm thanh hệ thống"
        }
    }

    fun setMediaVolume(volume: Int) {
        val manager = audioManager ?: return
        val maxVol = _state.value.maxMediaVolume
        val clamped = volume.coerceIn(0, maxVol)
        runCatching {
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, clamped, 0)
            _state.update { it.copy(mediaVolume = clamped) }
        }
    }

    fun setAppBrightness(brightness: Float) {
        val clamped = brightness.coerceIn(0.08f, 1.0f)
        _state.update { it.copy(appBrightness = clamped, hasCustomBrightness = true) }
    }

    fun openInternetPanel(): Boolean {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
        return startSafeIntent(intent) || startSafeIntent(Intent(Settings.ACTION_WIFI_SETTINGS))
    }

    fun openBluetoothSettings(): Boolean = startSafeIntent(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))

    fun openDisplaySettings(): Boolean = startSafeIntent(Intent(Settings.ACTION_DISPLAY_SETTINGS))

    fun openSoundSettings(): Boolean = startSafeIntent(Intent(Settings.ACTION_SOUND_SETTINGS))

    fun openSystemSettings(): Boolean = startSafeIntent(Intent(Settings.ACTION_SETTINGS))

    fun openHomeLauncherSettings(): Boolean {
        return startSafeIntent(Intent(Settings.ACTION_HOME_SETTINGS)) ||
            startSafeIntent(Intent(Settings.ACTION_SETTINGS))
    }

    fun copyToClipboard(label: String, text: String): Boolean {
        return runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return false
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
            true
        }.getOrDefault(false)
    }

    fun openDialer(): Boolean = startSafeIntent(Intent(Intent.ACTION_DIAL))

    fun openCamera(): Boolean {
        return startSafeIntent(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) ||
            startSafeIntent(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
    }

    fun openAlarms(): Boolean {
        return startSafeIntent(Intent(AlarmClock.ACTION_SHOW_ALARMS)) ||
            startSafeIntent(Intent(AlarmClock.ACTION_SET_ALARM))
    }

    private fun startSafeIntent(intent: Intent): Boolean {
        return runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun findTorchCameraId(): String? {
        val manager = cameraManager ?: return null
        return runCatching {
            manager.cameraIdList.firstOrNull { id ->
                val chars = manager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull()
    }
}

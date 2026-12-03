package com.canon.multicampro

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.canon.multicampro.data.driver.UsbPtpHardenedDriver
import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.ui.CameraStudioScreen
import com.canon.multicampro.ui.MultiCamViewModel
import com.canon.multicampro.ui.theme.DarkStudioProTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MultiCamViewModel by viewModels()

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            if (device?.vendorId != UsbPtpHardenedDriver.CANON_VID) return

            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> requestUsbPermissionAndBind(device)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val host = "usb-${device.deviceId}"
                    viewModel.slots.value.filter { it.host == host }.forEach {
                        viewModel.disconnectCamera(it.slotIndex)
                    }
                }
                ACTION_USB_PERMISSION -> {
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        bindUsbDeviceToFirstFreeSlot(device)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerUsbWatcher()
        scanExistingCanonUsbDevices()

        setContent {
            DarkStudioProTheme {
                CameraStudioScreen(viewModel = viewModel)
            }
        }
    }

    private fun registerUsbWatcher() {
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun scanExistingCanonUsbDevices() {
        val usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        usbManager.deviceList.values
            .firstOrNull { it.vendorId == UsbPtpHardenedDriver.CANON_VID }
            ?.let { requestUsbPermissionAndBind(it) }
    }

    private fun requestUsbPermissionAndBind(device: UsbDevice) {
        val usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        if (usbManager.hasPermission(device)) {
            bindUsbDeviceToFirstFreeSlot(device)
        } else {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val permissionIntent = Intent(ACTION_USB_PERMISSION).setPackage(packageName)
            val pi = PendingIntent.getBroadcast(this, device.deviceId, permissionIntent, flags or PendingIntent.FLAG_UPDATE_CURRENT)
            usbManager.requestPermission(device, pi)
        }
    }

    private fun bindUsbDeviceToFirstFreeSlot(device: UsbDevice) {
        val host = "usb-${device.deviceId}"
        val slots = viewModel.slots.value
        if (slots.any { it.host == host }) return
        val freeSlot = slots.firstOrNull { it.host.isBlank() }?.slotIndex ?: return
        viewModel.connectCamera(
            slotIndex = freeSlot,
            label = device.productName ?: "CANON USB",
            host = "usb-${device.deviceId}",
            port = 0,
            protocol = CameraProtocol.USB_PTP,
            username = "",
            password = ""
        )
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbReceiver) }
        super.onDestroy()
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.canon.multicampro.USB_PERMISSION"
    }
}

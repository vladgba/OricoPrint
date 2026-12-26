package org.oricoprint.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** Classic Bluetooth discovery and locally remembered printer selections. */
class PrinterPickerActivity : Activity() {
    private data class Printer(val address: String, val name: String)
    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }
    private val adapter by lazy { BluetoothAdapter.getDefaultAdapter() }
    private val found = linkedMapOf<String, Printer>()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private var registered = false
    private var searching = false
    private val finishSearch = Runnable { stopSearch(); status.text = "Search finished" }
    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                    val address = device.address ?: return
                    found[address] = Printer(address, device.name ?: "Unknown device")
                    render()
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    searching = false
                    handler.removeCallbacks(finishSearch)
                    status.text = "Search finished"
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        status = TextView(this).apply { text = "Choose a recent or paired device, or search nearby." }
        root.addView(status)
        root.addView(Button(this).apply { text = "Search for printers"; setOnClickListener { requestSearch() } })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(list) })
        setContentView(root)
        render()
    }

    private fun hasPermissions(): Boolean = if (Build.VERSION.SDK_INT >= 31) {
        checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestSearch() {
        if (!hasPermissions()) {
            val permissions = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            requestPermissions(permissions, 10)
            return
        }
        startSearch()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10) {
            if (hasPermissions()) startSearch() else status.text = "Bluetooth permissions are needed to search."
        }
    }

    @SuppressLint("MissingPermission")
    private fun startSearch() {
        val bluetooth = adapter
        if (bluetooth == null) { status.text = "Bluetooth is unavailable on this device."; return }
        if (!bluetooth.isEnabled) {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 11)
            return
        }
        stopSearch()
        found.clear()
        if (!registered) {
            val filter = IntentFilter().apply { addAction(BluetoothDevice.ACTION_FOUND); addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED) }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_EXPORTED) else {
                @Suppress("DEPRECATION")
                registerReceiver(receiver, filter)
            }
            registered = true
        }
        render()
        searching = bluetooth.startDiscovery()
        status.text = if (searching) "Searching nearby Bluetooth devices…" else "Search could not start. Check Bluetooth and location settings."
        if (searching) handler.postDelayed(finishSearch, 20000)
    }

    @Deprecated("Activity result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 11) {
            if (resultCode == RESULT_OK && hasPermissions()) startSearch() else status.text = "Bluetooth must be enabled to search."
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopSearch() {
        handler.removeCallbacks(finishSearch)
        if (searching && hasPermissions()) runCatching { adapter?.cancelDiscovery() }
        searching = false
    }

    override fun onStop() {
        stopSearch()
        if (registered) { unregisterReceiver(receiver); registered = false }
        super.onStop()
    }

    private fun recent(): List<Printer> = runCatching {
        val items = JSONArray(prefs.getString("recent_printers", "[]"))
        (0 until items.length()).mapNotNull { i ->
            val item = items.optJSONObject(i) ?: return@mapNotNull null
            val address = item.optString("address")
            if (!BluetoothAdapter.checkBluetoothAddress(address)) null else Printer(address, item.optString("name", "Printer"))
        }
    }.getOrDefault(emptyList())

    @SuppressLint("MissingPermission")
    private fun render() {
        list.removeAllViews()
        val recent = recent()
        fun section(title: String, printers: List<Printer>) {
            if (printers.isEmpty()) return
            list.addView(TextView(this).apply { text = title; textSize = 18f; setPadding(0, 20, 0, 4) })
            printers.forEach { printer ->
                list.addView(Button(this).apply {
                    text = "${printer.name}\n${printer.address}"
                    isAllCaps = false
                    setOnClickListener { choose(printer) }
                })
            }
        }
        section("Recent printers", recent)
        val paired = if (hasPermissions()) runCatching {
            adapter?.bondedDevices?.map { Printer(it.address, it.name ?: "Unknown device") }?.sortedBy { it.name } ?: emptyList()
        }.getOrDefault(emptyList()) else emptyList()
        val recentAddresses = recent.map { it.address }.toSet()
        section("Paired devices", paired.filterNot { it.address in recentAddresses })
        val known = recentAddresses + paired.map { it.address }
        section("Nearby devices", found.values.filterNot { it.address in known }.sortedBy { it.name })
    }

    private fun choose(printer: Printer) {
        val items = (listOf(printer) + recent().filterNot { it.address == printer.address }).take(10)
        val json = JSONArray()
        items.forEach { json.put(JSONObject().put("name", it.name).put("address", it.address)) }
        prefs.edit().putString("recent_printers", json.toString()).putString("mac", printer.address)
            .putString("printer_name", printer.name).apply()
        setResult(RESULT_OK, Intent().putExtra("address", printer.address).putExtra("name", printer.name))
        finish()
    }
}

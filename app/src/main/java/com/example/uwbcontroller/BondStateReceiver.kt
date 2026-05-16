package com.example.uwbcontroller

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.bluetooth.BluetoothDevice
import android.util.Log

private const val TAG ="BondStateReceiver"

class BondStateReceiver(private val listener: BondListener) : BroadcastReceiver() {
    interface BondListener {
        fun onBonded(device: BluetoothDevice)
        fun onBondFailed(device: BluetoothDevice, reason: Int)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (BluetoothDevice.ACTION_BOND_STATE_CHANGED == intent.action) {
            val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
            val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
            
            when (bondState) {
                BluetoothDevice.BOND_BONDED -> listener.onBonded(device)
                BluetoothDevice.BOND_NONE -> {
                    val reason = intent.getIntExtra("android.bluetooth.device.extra.REASON", BluetoothDevice.ERROR)
                    listener.onBondFailed(device, reason)
                }
            }
        }
    }
}
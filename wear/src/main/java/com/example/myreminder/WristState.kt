package com.example.myreminder

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Off-body sensor: 0 = not on the wrist, 1 = worn. */
object WristState {
    fun sensor(sm: SensorManager): Sensor? =
        sm.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, true)

    /**
     * Blocks for up to 1 second, so call it from a background thread only.
     * Returns false (treat as worn) when there is no sensor or no reading, so alerts are not lost.
     */
    fun isOffWrist(context: Context): Boolean {
        val sm = context.getSystemService(SensorManager::class.java) ?: return false
        val offBody = sensor(sm) ?: return false
        val latch = CountDownLatch(1)
        var off = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                off = event.values[0] == 0f
                latch.countDown()
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sm.registerListener(listener, offBody, SensorManager.SENSOR_DELAY_NORMAL, Handler(Looper.getMainLooper()))
        try {
            latch.await(1, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
        }
        sm.unregisterListener(listener)
        return off
    }
}

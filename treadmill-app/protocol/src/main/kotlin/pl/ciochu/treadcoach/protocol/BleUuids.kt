package pl.ciochu.treadcoach.protocol

import java.util.UUID

object BleUuids {
    val CCCD: UUID = uuid16(0x2902)

    // Fitness Machine Service
    val FTMS_SERVICE: UUID = uuid16(0x1826)
    val FTMS_FEATURE: UUID = uuid16(0x2ACC)
    val FTMS_TREADMILL_DATA: UUID = uuid16(0x2ACD)
    val FTMS_TRAINING_STATUS: UUID = uuid16(0x2AD3)
    val FTMS_SPEED_RANGE: UUID = uuid16(0x2AD4)
    val FTMS_INCLINE_RANGE: UUID = uuid16(0x2AD5)
    val FTMS_CONTROL_POINT: UUID = uuid16(0x2AD9)
    val FTMS_STATUS: UUID = uuid16(0x2ADA)

    // FitShow modules
    val FITSHOW_SERVICE: UUID = uuid16(0xFFF0)
    val FITSHOW_NOTIFY: UUID = uuid16(0xFFF1)
    val FITSHOW_WRITE: UUID = uuid16(0xFFF2)

    // Seen on the Corciano Giro "LJJ-sports" module (advertised instead of FTMS)
    val LJJ_VENDOR_SERVICE: UUID = uuid16(0xFFB0)
    val TENCENT_SERVICE: UUID = uuid16(0xFEE7)

    // Device Information
    val DEVICE_INFO_SERVICE: UUID = uuid16(0x180A)
    val MANUFACTURER_NAME: UUID = uuid16(0x2A29)
    val MODEL_NUMBER: UUID = uuid16(0x2A24)
    val FIRMWARE_REVISION: UUID = uuid16(0x2A26)

    // Heart rate
    val HEART_RATE_SERVICE: UUID = uuid16(0x180D)
    val HEART_RATE_MEASUREMENT: UUID = uuid16(0x2A37)

    // Running Speed and Cadence (virtual foot pod)
    val RSC_SERVICE: UUID = uuid16(0x1814)
    val RSC_MEASUREMENT: UUID = uuid16(0x2A53)
    val RSC_FEATURE: UUID = uuid16(0x2A54)
    val SENSOR_LOCATION: UUID = uuid16(0x2A5D)
}

package com.example.uwbcontroller

import java.util.UUID

object Const {
    private const val PREFIX = "UWB_ADDR:"

    // 본인이 생성한 고유 UUID 문자열을 넣으세요.
    const val UWB_SERVICE_UUID_STRING = "7b83c104-1234-4567-89ab-123456789abc"

    val SERVICE_UUID: UUID = UUID.fromString(UWB_SERVICE_UUID_STRING)

    // UWB 세션 ID (양측이 동일해야 함)
    const val UWB_SESSION_ID = 1234

    fun makeUwbMsg(address: String): String {
        return "$PREFIX$address"
    }

    fun parseUwbMsg(msg: String): String? {
        return if (msg.startsWith(PREFIX)) {
            msg.substring(PREFIX.length)
        } else {
            null
        }
    }
}

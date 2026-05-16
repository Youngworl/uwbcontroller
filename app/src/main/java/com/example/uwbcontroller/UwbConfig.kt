package com.example.uwbcontroller

data class UwbConfig(
    val sessionId: Int,
    val address: String,
    val channel: Int,
    val preambleIndex: Int
)

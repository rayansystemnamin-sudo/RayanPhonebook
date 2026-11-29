package com.rayansystem.phonebook

import java.security.MessageDigest

fun pinDigest(pin: String): String = MessageDigest.getInstance("SHA-256")
    .digest(pin.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

package io.github.reosam.rex.source

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin

/** iPhone: Ktor on the system's own URLSession. */
internal actual fun defaultHttpClient(): HttpClient = HttpClient(Darwin)

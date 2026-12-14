package com.example.sensoriall

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.junit.Assert.*
import org.junit.Test

/** Uso um servidor local de teste para conferir o HTTP sem criar registros na API Socorro real. */
class SocorroTransportTest {
    @Test fun postsUtf8JsonAndReadsConfirmation() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        // A porta zero pede uma porta livre; o servidor captura exatamente o que o transporte enviou.
        var method = ""
        var contentType = ""
        var body = ""
        server.createContext("/socorro/") { exchange ->
            method = exchange.requestMethod
            contentType = exchange.requestHeaders.getFirst("Content-Type")
            body = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val response = """{"status":"sucesso","id":105}""".toByteArray()
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val json = """{"usuario":"João","tipo_registro":2,"velocidade":18.0,"temperatura":24.5,"pressao":1008.25}"""
            val result = SocorroTransport.post("http://127.0.0.1:${server.address.port}/socorro/", json)
            assertEquals("POST", method)
            assertEquals("application/json; charset=utf-8", contentType)
            assertEquals(json, body)
            assertEquals(200, result.code)
            assertTrue(result.body.contains("105"))
        } finally { server.stop(0) }
    }
    @Test fun returnsServerErrorsAndDoesNotFollowRedirects() {
        // Mesmo recebendo erro ou redirecionamento, quero inspecionar a resposta original sem repetir o POST.
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var redirected = false
        server.createContext("/error") { exchange ->
            val response = """{"status":"erro","mensagem":"Falha"}""".toByteArray()
            exchange.sendResponseHeaders(500, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.createContext("/redirect") { exchange ->
            exchange.responseHeaders.add("Location", "/target")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/target") { exchange -> redirected = true; exchange.sendResponseHeaders(200, -1); exchange.close() }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            assertEquals(500, SocorroTransport.post("$base/error", "{}").code)
            assertEquals(302, SocorroTransport.post("$base/redirect", "{}").code)
            assertFalse(redirected)
        } finally { server.stop(0) }
    }
}

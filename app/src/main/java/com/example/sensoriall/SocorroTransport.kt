package com.example.sensoriall

import java.net.HttpURLConnection
import java.net.URL

/** Faço o POST com a conexão nativa, sem redirecionar nem repetir automaticamente um registro. */
internal object SocorroTransport {
    data class Response(val code: Int, val body: String)

    fun post(endpoint: String, json: String): Response {
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            // Calculo o tamanho em bytes UTF-8, pois nomes com acentos podem ocupar mais de um byte por letra.
            val bytes = json.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            // Em respostas de erro, leio errorStream para também guardar a mensagem devolvida pelo servidor.
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use {
                // Leio até um caractere além do limite de 16.384 para detectar respostas grandes demais.
                val buffer = CharArray(16_385)
                var size = 0
                while (size < buffer.size) {
                    val read = it.read(buffer, size, buffer.size - size)
                    if (read < 0) break
                    size += read
                }
                require(size <= 16_384) { "Resposta muito grande" }
                String(buffer, 0, size)
            }.orEmpty()
            return Response(code, body)
        } finally {
            // Libero a conexão mesmo se ocorrer erro ao enviar ou ler a resposta.
            connection.disconnect()
        }
    }
}

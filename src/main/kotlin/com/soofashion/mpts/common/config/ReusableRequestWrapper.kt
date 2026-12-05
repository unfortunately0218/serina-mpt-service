package com.soofashion.mpts.common.config

import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader

class ReusableRequestWrapper(
    request: HttpServletRequest
) : HttpServletRequestWrapper(request) {

    private val body: ByteArray =
        request.inputStream.readBytes()

    fun getBody(): String {
        return body.toString(Charsets.UTF_8)
    }

    override fun getInputStream(): ServletInputStream {

        val inputStream = ByteArrayInputStream(body)

        return object : ServletInputStream() {

            override fun read(): Int {
                return inputStream.read()
            }

            override fun isFinished(): Boolean {
                return inputStream.available() == 0
            }

            override fun isReady(): Boolean {
                return true
            }

            override fun setReadListener(readListener: ReadListener?) {

            }
        }
    }

    override fun getReader(): BufferedReader {
        return BufferedReader(
            InputStreamReader(inputStream)
        )
    }
}
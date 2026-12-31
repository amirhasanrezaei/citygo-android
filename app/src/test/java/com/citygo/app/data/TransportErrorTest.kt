package com.citygo.app.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class TransportErrorTest {
    @Test fun labelsOnlyEndpointConnectionFailuresAsUnreachable() {
        assertEquals("offline", ConnectException().transportError())
        assertEquals("offline", UnknownHostException().transportError())
        assertEquals("timeout", SocketTimeoutException().transportError())
        assertEquals("timeout", InterruptedIOException("timeout").transportError())
        assertEquals("interrupted", IOException("unexpected end of stream", EOFException()).transportError())
        assertEquals("server_error", SSLHandshakeException("certificate").transportError())
    }
}

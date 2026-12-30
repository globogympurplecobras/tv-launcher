package uk.jon.launcher

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/*
 * Talks to an Android TV the way Google's own phone remote does ("Android TV Remote" protocol, version 2):
 * paired once with a code shown on the TV (port 6467), then button presses and links (port 6466), all over
 * the home network. Message numbers follow github.com/tronikos/androidtvremote2. Plain JVM code, no Android.
 */

/** This device's identity to the TV: a key and a self-signed certificate, made once and kept. */
class RemoteIdentity private constructor(val key: PrivateKey, val certificate: X509Certificate) {

    fun socketFactory() = SSLContext.getInstance("TLS").apply {
        init(arrayOf(OnlyKey(key, certificate)), arrayOf(AnyServer), SecureRandom())
    }.socketFactory

    /** Always offers our one certificate, whatever the TV says it's looking for. */
    private class OnlyKey(val key: PrivateKey, val certificate: X509Certificate) : X509ExtendedKeyManager() {
        override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = arrayOf("remote")
        override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = "remote"
        override fun chooseEngineClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = "remote"
        override fun getServerAliases(type: String?, issuers: Array<out Principal>?): Array<String>? = null
        override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        override fun getCertificateChain(alias: String?) = arrayOf(certificate)
        override fun getPrivateKey(alias: String?) = key
    }

    /** TVs sign their own certificates, so there's nobody to check them with; the pairing code proves it's the right TV. */
    private object AnyServer : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {
        fun loadOrCreate(dir: File): RemoteIdentity {
            val keyFile = File(dir, "tv-remote.key")
            val certFile = File(dir, "tv-remote.crt")
            runCatching {
                return RemoteIdentity(
                    KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes())),
                    parse(certFile.readBytes()),
                )
            }
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val der = selfSigned(pair.public.encoded, pair.private)
            keyFile.writeBytes(pair.private.encoded)
            certFile.writeBytes(der)
            return RemoteIdentity(pair.private, parse(der))
        }

        private fun parse(der: ByteArray) =
            CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate

        // A minimal certificate written by hand (Android has no public way to make one): name "atvremote", 2020 to 2049.
        private fun selfSigned(publicKey: ByteArray, key: PrivateKey): ByteArray {
            val sha256WithRsa = seq(byteArrayOf(0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B, 0x05, 0x00))
            val name = seq(der(0x31, seq(byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03), der(0x0C, "atvremote".toByteArray()))))
            val dates = seq(der(0x17, "200101000000Z".toByteArray()), der(0x17, "491231235959Z".toByteArray()))
            val serial = der(0x02, BigInteger(64, SecureRandom()).setBit(62).toByteArray())
            val body = seq(der(0xA0, byteArrayOf(2, 1, 2)), serial, sha256WithRsa, name, dates, name, publicKey)
            val signature = Signature.getInstance("SHA256withRSA").apply { initSign(key); update(body) }.sign()
            return seq(body, sha256WithRsa, der(0x03, byteArrayOf(0), signature))
        }

        private fun seq(vararg parts: ByteArray) = der(0x30, *parts)

        private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
            val size = parts.sumOf { it.size }
            val out = ByteArrayOutputStream()
            out.write(tag)
            when {
                size < 0x80 -> out.write(size)
                size < 0x100 -> { out.write(0x81); out.write(size) }
                else -> { out.write(0x82); out.write(size shr 8); out.write(size) }
            }
            parts.forEach { out.write(it) }
            return out.toByteArray()
        }
    }
}

/** Just enough of the "protobuf" format for this protocol. */
internal class Proto {
    private val out = ByteArrayOutputStream()

    fun int(field: Int, value: Int) = apply { varint(field shl 3); varint(value) }
    fun bytes(field: Int, value: ByteArray) = apply { varint(field shl 3 or 2); varint(value.size); out.write(value) }
    fun text(field: Int, value: String) = bytes(field, value.toByteArray())
    fun message(field: Int, value: Proto) = bytes(field, value.toBytes())
    fun toBytes(): ByteArray = out.toByteArray()

    private fun varint(value: Int) {
        var v = value
        while (v and 0x7F.inv() != 0) { out.write(v and 0x7F or 0x80); v = v ushr 7 }
        out.write(v)
    }

    companion object {
        /** Field number to value: Long for numbers, ByteArray for text and messages inside messages. */
        fun parse(data: ByteArray): Map<Int, Any> {
            val fields = HashMap<Int, Any>()
            val input = data.inputStream()
            while (true) {
                val tag = readVarint(input)?.toInt() ?: return fields
                when (tag and 7) {
                    0 -> fields[tag ushr 3] = readVarint(input) ?: return fields
                    1 -> input.skip(8)
                    2 -> {
                        val size = readVarint(input)?.toInt() ?: return fields
                        if (size < 0 || size > input.available()) throw IOException("Damaged message")
                        fields[tag ushr 3] = ByteArray(size).also { input.read(it) }
                    }
                    5 -> input.skip(4)
                    else -> throw IOException("Damaged message")
                }
            }
        }

        /** Null at the end of the stream. */
        fun readVarint(input: InputStream): Long? {
            var value = 0L
            for (shift in 0..63 step 7) {
                val b = input.read()
                if (b < 0) return null
                value = value or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return value
            }
            throw IOException("Damaged message")
        }
    }
}

private fun Map<Int, Any>.message(field: Int): Map<Int, Any>? = (this[field] as? ByteArray)?.let { Proto.parse(it) }

/** [step] is how far it had got, for the setup page to show. */
class TvUnreachableException(val step: String, cause: Exception) : IOException("$step: ${cause.javaClass.simpleName} ${cause.message.orEmpty()}".trim(), cause)

private class Link(identity: RemoteIdentity, host: String, port: Int, timeoutMs: Int, readMs: Int = timeoutMs) : Closeable {
    val socket: SSLSocket

    init {
        val plain = Socket()
        var step = "connecting"
        try {
            plain.connect(InetSocketAddress(host, port), timeoutMs)
            plain.soTimeout = readMs
            step = "secure link"
            socket = identity.socketFactory().createSocket(plain, host, port, true) as SSLSocket
            socket.startHandshake()
        } catch (e: Exception) {
            plain.close()
            throw TvUnreachableException(step, e)
        }
    }

    private val input = socket.inputStream.buffered()

    fun send(message: Proto) {
        val body = message.toBytes()
        val out = ByteArrayOutputStream()
        var size = body.size
        while (size > 0x7F) { out.write(size and 0x7F or 0x80); size = size ushr 7 }
        out.write(size)
        out.write(body)
        socket.outputStream.write(out.toByteArray())
        socket.outputStream.flush()
    }

    fun receive(): Map<Int, Any> {
        val size = Proto.readVarint(input)?.toInt() ?: throw IOException("The TV closed the connection")
        if (size < 0 || size > 1_000_000) throw IOException("Damaged message")
        val body = ByteArray(size)
        var done = 0
        while (done < size) {
            val n = input.read(body, done, size - done)
            if (n < 0) throw IOException("The TV closed the connection")
            done += n
        }
        return Proto.parse(body)
    }

    override fun close() = runCatching { socket.close() }.let { }
}

class WrongCodeException : IOException("That code isn't right")

/** The TV is there, but wouldn't do what it was asked. */
class TvRefusedException : IOException("The TV refused the command")

/** One pairing attempt. [start] makes the TV show its code; [finish] sends the code back. Both block. */
class TvPairing(private val identity: RemoteIdentity, private val host: String, private val name: String, private val port: Int = 6467) : Closeable {
    private var link: Link? = null

    fun start() {
        val link = Link(identity, host, port, 10_000).also { this.link = it }
        link.send(outer().message(10, Proto().text(1, "atvremote").text(2, name)))
        val hexadecimal = Proto().int(1, 3).int(2, 6)
        while (true) {
            val m = checked(link.receive())
            when {
                11 in m -> link.send(outer().message(20, Proto().message(1, hexadecimal).int(3, 1)))
                20 in m -> link.send(outer().message(30, Proto().message(1, hexadecimal).int(2, 1)))
                31 in m -> return
                else -> throw IOException("Unexpected answer from the TV")
            }
        }
    }

    /** Throws [WrongCodeException] if the code can't be the one on the TV (the TV isn't told, so it can be typed again). */
    fun finish(code: String) {
        val link = link ?: throw IOException("Not connected")
        val bytes = code.chunked(2).map { it.toIntOrNull(16)?.toByte() ?: throw WrongCodeException() }
        if (code.length != 6) throw WrongCodeException()
        val ours = identity.certificate.publicKey as RSAPublicKey
        val theirs = link.socket.session.peerCertificates[0].publicKey as RSAPublicKey
        val secret = MessageDigest.getInstance("SHA-256").run {
            for (n in listOf(ours.modulus, ours.publicExponent, theirs.modulus, theirs.publicExponent)) update(unsigned(n))
            update(byteArrayOf(bytes[1], bytes[2]))
            digest()
        }
        if (secret[0] != bytes[0]) throw WrongCodeException()
        link.send(outer().message(40, Proto().bytes(1, secret)))
        if (41 !in checked(link.receive())) throw IOException("The TV didn't accept the code")
    }

    override fun close() {
        link?.close()
    }

    private fun outer() = Proto().int(1, 2).int(2, 200)

    private fun checked(message: Map<Int, Any>) = message.also {
        if (it[2] != 200L) throw IOException("The TV refused (${it[2]})")
    }

    private fun unsigned(n: BigInteger): ByteArray = n.toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
}

/** What to send: a remote button (Android key code), or a link for the TV to open. */
sealed interface TvCommand {
    data class Key(val code: Int) : TvCommand
    data class Link(val link: String) : TvCommand
}

object TvRemote {
    private const val PING = 1
    private const val KEY = 2
    private const val IME = 4
    private const val POWER = 32
    private const val APP_LINK = 512

    /**
     * Connects to a paired TV and sends [command]. Blocking; throws if the TV can't be reached or has forgotten us.
     * With [watchMs], stays on that long and returns the app the TV says is on screen afterwards (null if it doesn't say).
     */
    fun send(identity: RemoteIdentity, host: String, command: TvCommand, watchMs: Long = 0, port: Int = 6466): String? {
        // Some TVs are slow to answer, so they get longer once connected; a TV that's off is still given up on quickly.
        Link(identity, host, port, 3_000, readMs = 8_000).use { link ->
            var app: String? = null
            // Telling us which app is on screen comes with the "keyboard" feature, so that's asked for only when watching.
            var features = PING or KEY or POWER or APP_LINK or (if (watchMs > 0) IME else 0)
            val giveUp = System.currentTimeMillis() + 15_000
            var agreed = false
            while (true) {
                if (System.currentTimeMillis() > giveUp) throw TvUnreachableException("getting ready", IOException("too slow"))
                val m = try {
                    link.receive()
                } catch (e: SocketTimeoutException) {
                    if (agreed) break   // it never said "ready", but everything before that went well: worth a try
                    throw TvUnreachableException("getting ready", e)
                } catch (e: IOException) {
                    throw TvUnreachableException(if (agreed) "getting ready" else "first hello", e)
                }
                if (2 in m) agreed = true
                m.message(20)?.let { app = appName(it) ?: app }
                if (answer(link, m) { supported -> features = features and supported; features }) break
            }
            link.send(
                when (command) {
                    is TvCommand.Key -> Proto().message(10, Proto().int(1, command.code).int(2, 3))
                    is TvCommand.Link -> Proto().message(90, Proto().text(1, command.link))
                }
            )
            // Stay a moment, so the TV has read the command before the connection goes.
            val until = System.currentTimeMillis() + maxOf(watchMs, 600)
            while (true) {
                val left = until - System.currentTimeMillis()
                if (left <= 0) break
                link.socket.soTimeout = left.toInt().coerceAtLeast(1)
                // Time up, or the TV has hung up: either way it has had the command.
                val m = try { link.receive() } catch (e: IOException) { break }
                m.message(20)?.let { app = appName(it) ?: app }
                m.message(3)?.let { throw TvRefusedException() }
                answer(link, m) { features }
            }
            return app
        }
    }

    /** Replies to what the TV asks. True once the TV is ready for commands. */
    private fun answer(link: Link, m: Map<Int, Any>, features: (Int) -> Int): Boolean {
        m.message(1)?.let {
            val chosen = features((it[1] as? Long)?.toInt() ?: 0)
            val us = Proto().int(3, 1).text(4, "1").text(5, "atvremote").text(6, "1.0.0")
            link.send(Proto().message(1, Proto().int(1, chosen).message(2, us)))
        }
        if (2 in m) link.send(Proto().message(2, Proto().int(1, features(-1))))
        m.message(8)?.let { link.send(Proto().message(9, Proto().int(1, (it[1] as? Long)?.toInt() ?: 0))) }
        return 40 in m
    }

    private fun appName(m: Map<Int, Any>) = (m.message(1)?.get(12) as? ByteArray)?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
}

package com.marco90.mlfilemanager.viewer

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.marco90.mlfilemanager.net.RemoteDevice
import com.marco90.mlfilemanager.net.RemoteFtp
import com.marco90.mlfilemanager.net.RemoteItem
import com.marco90.mlfilemanager.net.RemoteLogin
import org.apache.commons.net.ftp.FTPClient
import java.io.IOException
import java.io.InputStream

/** Indirizzo interno di un file del server, solo per il lettore. */
fun remoteUri(item: RemoteItem): Uri = Uri.Builder().scheme("mlftp").authority("server").path(item.path).build()

/**
 * Legge un file del server a pezzi, per riprodurlo senza scaricarlo prima.
 * Ha una connessione tutta sua: a ogni salto nel filmato se ne apre una nuova dal punto richiesto.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class FtpDataSource(
    private val device: RemoteDevice,
    private val login: RemoteLogin,
    private val sizes: Map<String, Long>,
) : BaseDataSource(true) {
    private var client: FTPClient? = null
    private var input: InputStream? = null
    private var uri: Uri? = null
    private var left = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        val path = dataSpec.uri.path ?: throw IOException("File non valido")
        val size = sizes[path] ?: throw IOException("File non trovato")
        if (dataSpec.position > size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        left = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else size - dataSpec.position
        if (left > 0) {
            val c = RemoteFtp.connect(device, login)
            client = c
            c.restartOffset = dataSpec.position
            input = c.retrieveFileStream(path) ?: throw IOException("Il server non invia il file")
        }
        opened = true
        transferStarted(dataSpec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val n = input?.read(buffer, offset, minOf(length.toLong(), left).toInt()) ?: -1
        if (n < 0) throw IOException("Collegamento interrotto")
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try { input?.close() } catch (_: IOException) { }
        input = null
        // Niente completePendingCommand: con una lettura a metà potrebbe restare in attesa
        try { client?.disconnect() } catch (_: IOException) { }
        client = null
        if (opened) { opened = false; transferEnded() }
    }

    class Factory(private val device: RemoteDevice, private val login: RemoteLogin, items: List<RemoteItem>) : DataSource.Factory {
        private val sizes = items.associate { it.path to it.size }
        override fun createDataSource() = FtpDataSource(device, login, sizes)
    }
}

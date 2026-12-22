package com.dvguzman.tanatl

import android.content.Context
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// A short-lived, app-only descriptor. The player never sees a server URL, username or password.
object NetworkStreams {
    private class Ticket(val accounts: AccountStore,val copy: RemoteCopy)
    private val active = ConcurrentHashMap<Uri,Ticket>()

    fun register(store: AccountStore, copy: RemoteCopy): Uri {
        val uri = Uri.Builder().scheme("content").authority(ShareProvider.AUTH)
            .appendPath("stream").appendPath(UUID.randomUUID().toString()).appendPath(copy.item.name).build()
        active[uri] = Ticket(store,copy)
        return uri
    }
    fun forget(uri: Uri) { active.remove(uri) }

    fun descriptor(context: Context, uri: Uri): ParcelFileDescriptor {
        if (Binder.getCallingUid() != Process.myUid()) throw FileNotFoundException()
        val ticket = active[uri] ?: throw FileNotFoundException()
        return openReadOnly(context,ticket.accounts,ticket.copy) { active[uri] === ticket }
    }

    internal fun openReadOnly(
        context: Context, accounts: AccountStore, copy: RemoteCopy, available: () -> Boolean
    ): ParcelFileDescriptor {
        val worker = HandlerThread("Tanatl multimedia").apply { start() }
        val callback = object : ProxyFileDescriptorCallback() {
            var stream: SeekReader? = null
            override fun onGetSize() = copy.item.size
            override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                try {
                    if (!available()) throw IOException()
                    val reader = stream ?: SeekReader(accounts.read(copy.parent.id).openDrive(),copy)
                        .also { stream = it }
                    return reader.read(offset,data,size)
                } catch (_: Exception) {
                    throw ErrnoException("read",OsConstants.EIO)
                }
            }
            override fun onRelease() {
                try { stream?.close() } finally { worker.quitSafely() }
            }
        }
        return try {
            context.getSystemService(StorageManager::class.java)
                .openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY,callback,Handler(worker.looper))
        } catch (_: Exception) {
            worker.quitSafely()
            throw FileNotFoundException("Reproducción remota no disponible.")
        }
    }
}

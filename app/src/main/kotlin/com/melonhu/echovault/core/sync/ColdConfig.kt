package com.melonhu.echovault.core.sync

import com.melonhu.echovault.crypto.atomicWrite
import com.melonhu.echovault.storage.StorageTierManager
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile

internal class ColdConfig(private val storage: StorageTierManager) {
    private val file get() = File(storage.ceDatabaseDir().parentFile, "cold.config")

    fun save(destination: Destination) = storage.withPublicationLock {
        val prior = load()
        require(prior == null || (prior.base == destination.base && prior.region == destination.region))
        val buffer = object : ByteArrayOutputStream() {
            fun wipe() = buf.fill(0)
        }
        try {
            DataOutputStream(buffer).use {
                it.writeUTF(destination.base)
                it.writeUTF(destination.user)
                it.writeUTF(destination.password)
                it.writeUTF(destination.region)
            }
            val bytes = buffer.toByteArray()
            try {
                require(bytes.size <= 16384)
                atomicWrite(file) { storage.keys().audio.seal(bytes.inputStream(), bytes.size.toLong(), it) }
            } finally {
                bytes.fill(0)
            }
        } finally {
            buffer.wipe()
        }
    }

    fun load(): Destination? {
        if (!file.isFile) return null
        return RandomAccessFile(file, "r").use { fd ->
            storage.keys().audio.open(fd).use { reader ->
                require(reader.length in 1..16384)
                val input = DataInputStream(reader)
                val dest = Destination(input.readUTF(), input.readUTF(), input.readUTF(), input.readUTF())
                check(input.read() == -1)
                dest
            }
        }
    }
}

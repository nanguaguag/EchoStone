package com.melonhu.echovault.storage

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Nested publication -> migration must reuse the current thread's OS lock. */
internal class VaultLock(private val name: String) {
    private val mutex = ReentrantLock()
    private var held: File? = null

    fun <T> run(directory: File, action: () -> T): T = mutex.withLock {
        val file = File(directory, name)
        if (mutex.holdCount > 1) {
            check(held == file)
            return@withLock action()
        }
        Files.createDirectories(directory.toPath())
        RandomAccessFile(file, "rw").use { handle ->
            handle.channel.lock().use {
                held = file
                try {
                    action()
                } finally {
                    held = null
                }
            }
        }
    }
}

package com.trm.sightline.core.data

import androidx.datastore.core.InterProcessCoordinator
import androidx.datastore.core.ReadScope
import androidx.datastore.core.Storage
import androidx.datastore.core.StorageConnection
import androidx.datastore.core.WriteScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

internal class InMemoryStorage<T>(initial: T) : Storage<T> {
  private var value: T = initial

  override fun createConnection(): StorageConnection<T> =
    object : StorageConnection<T> {
      override suspend fun <R> readScope(block: suspend ReadScope<T>.(locked: Boolean) -> R): R =
        block(ReadScopeImpl(), true)

      override suspend fun writeScope(block: suspend WriteScope<T>.() -> Unit) =
        block(WriteScopeImpl())

      override val coordinator: InterProcessCoordinator = InMemoryCoordinator()

      override fun close() = Unit

      private inner class ReadScopeImpl : ReadScope<T> {
        override suspend fun readData(): T = value

        override fun close() = Unit
      }

      private inner class WriteScopeImpl : WriteScope<T> {
        override suspend fun readData(): T = value

        override suspend fun writeData(value: T) {
          this@InMemoryStorage.value = value
        }

        override fun close() = Unit
      }
    }

  private class InMemoryCoordinator : InterProcessCoordinator {
    private var version = 0

    override val updateNotifications: Flow<Unit> = emptyFlow()

    override suspend fun <T> lock(block: suspend () -> T): T = block()

    override suspend fun <T> tryLock(block: suspend (Boolean) -> T): T = block(true)

    override suspend fun getVersion(): Int = version

    override suspend fun incrementAndGetVersion(): Int {
      version += 1
      return version
    }
  }
}

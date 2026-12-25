/*
 * Copyright 2026 Andrew Aylett
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package uk.aylett.packslip

import dev.sigstore.KeylessVerifier
import dev.sigstore.TrustedRootProvider
import dev.sigstore.json.JsonParseException
import dev.sigstore.trustroot.SigstoreTrustedRoot
import dev.sigstore.tuf.FileSystemTufStore
import dev.sigstore.tuf.SigstoreTufClient
import dev.sigstore.tuf.model.Root
import dev.sigstore.tuf.model.RootRole
import dev.sigstore.tuf.model.Snapshot
import dev.sigstore.tuf.model.Targets
import dev.sigstore.tuf.model.Timestamp
import java.io.File
import java.io.InputStream
import java.time.Duration

/**
 * The keys that Sigstore signs with, kept up to date.
 *
 * Sigstore publishes them with [TUF](https://theupdateframework.io/), so whoever controls the network
 * can stop us from hearing about new keys, but cannot choose them or take us back to old ones. If we
 * cannot refresh the keys, for whatever reason, we carry on with the last ones that we had.
 */
public class SigstoreKeys internal constructor(
  private val directory: File,
  private val onFailure: (Exception) -> Unit,
  private val bundledKeys: String,
  tuf: SigstoreTufClient.Builder,
) {
  /**
   * @param directory where to remember the keys. Losing it only means starting again from the ones
   *   that this was built with.
   * @param onFailure is told why the keys could not be refreshed
   */
  public constructor(directory: File, onFailure: (Exception) -> Unit) : this(
    directory,
    onFailure,
    bundledKeys(),
    SigstoreTufClient.builder().usePublicGoodInstance(),
  )

  private val client by lazy { tuf.tufCacheLocation(directory.toPath()).build() }
  private var verifier: KeylessVerifier? = null
  private var checkedAt = 0L

  /** Why the keys may be out of date, or null if they are not. */
  internal var failure: Exception? = null
    private set

  /** Uses the latest keys, which may mean fetching them first. */
  @Synchronized
  internal fun verifier(): KeylessVerifier {
    val now = System.nanoTime()
    verifier?.let { if (now - checkedAt < CHECK_INTERVAL.toNanos()) return it }
    failure =
      try {
        refresh()
        null
      } catch (e: Exception) {
        onFailure(e)
        e
      }
    checkedAt = now
    return verifierFor(client.sigstoreTrustedRoot ?: lastKeys()).also { verifier = it }
  }

  private fun refresh() {
    try {
      // This does nothing if it worked in the last day.
      client.update()
    } catch (e: Exception) {
      if (!discardDamagedFiles()) throw e
      client.update()
    }
  }

  /**
   * The client writes over its files in place, so being stopped part-way leaves one that it can never
   * read again, and it does not replace that by itself.
   *
   * The rest are what stop anybody from taking us back to old keys. So this looks at the files
   * themselves, and keeps any that can be read: the client fails in the same way if it is the network
   * that sends it nonsense.
   *
   * @return whether there were any
   */
  private fun discardDamagedFiles(): Boolean {
    val store = FileSystemTufStore.newFileSystemStore(directory.toPath())
    val damaged =
      METADATA.filter { (role, type) ->
        val file = File(directory, "$role.json")
        try {
          // The client would take an empty file for a null.
          file.exists() && (file.length() == 0L || store.readMeta(role, type).isEmpty)
        } catch (_: JsonParseException) {
          true
        }
      }
    damaged.keys.forEach(store::clearMeta)
    return damaged.isNotEmpty()
  }

  /** The client checked these before it saved them, but will not return them unless it is online. */
  private fun lastKeys(): SigstoreTrustedRoot =
    try {
      File(directory, "targets/trusted_root.json").inputStream().use(SigstoreTrustedRoot::from)
    } catch (_: Exception) {
      // There may not be any yet.
      SigstoreTrustedRoot.from(bundledKeys.byteInputStream())
    }

  internal companion object {
    /** Long enough that checking several projects does not wait for the network each time. */
    private val CHECK_INTERVAL = Duration.ofMinutes(1)

    /** What the client remembers, by the names of its files. */
    private val METADATA =
      mapOf(
        RootRole.ROOT to Root::class.java,
        RootRole.TIMESTAMP to Timestamp::class.java,
        RootRole.SNAPSHOT to Snapshot::class.java,
        RootRole.TARGETS to Targets::class.java,
      )

    // Not relative to this class, as R8 moves the class to another package but leaves the file.
    private const val BUNDLED_KEYS = "/uk/aylett/packslip/trusted_root.json"

    fun bundledKeys(): String {
      val keys: InputStream? = SigstoreKeys::class.java.getResourceAsStream(BUNDLED_KEYS)
      checkNotNull(keys) { "This app was built without Sigstore's keys, so cannot verify anything" }
      return keys.use { it.readBytes().decodeToString() }
    }

    fun verifierFor(keys: SigstoreTrustedRoot): KeylessVerifier =
      KeylessVerifier.builder().trustedRootProvider(TrustedRootProvider { keys }).build()
  }
}

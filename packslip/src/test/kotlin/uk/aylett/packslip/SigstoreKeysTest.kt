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

import com.sun.net.httpserver.HttpServer
import dev.sigstore.tuf.RootProvider
import dev.sigstore.tuf.SigstoreTufClient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.time.Duration
import java.time.Instant
import java.util.Base64

/** Sigstore's library tests the rules of TUF. This is about what we do with the answers. */
class SigstoreKeysTest {
  @TempDir
  lateinit var folder: File

  private val sigstore = FakeSigstore()
  private val failures = mutableListOf<Exception>()
  private val bundle =
    checkNotNull(javaClass.getResource("/bundles/hk-2.8.0.sigstore.json")).readText()

  @AfterEach
  fun stop() = sigstore.stop()

  /** As if the app had just started. */
  private fun keys(bundled: String = OLD_KEYS) =
    SigstoreKeys(folder, failures::add, bundled, sigstore.client())

  private fun assertAccepts(keys: SigstoreKeys) =
    assertEquals(null, refusal(keys)) { "Failures: $failures" }

  private fun assertRefuses(keys: SigstoreKeys) =
    assertNotNull(refusal(keys)) { "Failures: $failures" }

  /** Why these keys do not vouch for our release, or null if they do. */
  private fun refusal(keys: SigstoreKeys): Exception? =
    try {
      BundleVerifier(keys).verify(bundle, ProjectName.parse("jdx/hk"))
      null
    } catch (e: VerificationException) {
      e
    } catch (e: IOException) {
      e
    }

  @Test
  fun `learns new keys and remembers them`() {
    sigstore.publish(NEW_KEYS)
    assertAccepts(keys())
    assertEquals(emptyList<Exception>(), failures)
    sigstore.stop()
    assertAccepts(keys())
    assertEquals(1, failures.size)
  }

  @Test
  fun `forgets old keys`() {
    sigstore.publish(OLD_KEYS)
    assertRefuses(keys(bundled = NEW_KEYS))
    assertEquals(emptyList<Exception>(), failures)
  }

  @Test
  fun `uses the bundled keys until it has any others`() {
    sigstore.stop()
    assertAccepts(keys(bundled = NEW_KEYS))
    assertEquals(1, failures.size)
  }

  @Test
  fun `says if the keys may be why a signature is not valid`() {
    sigstore.stop()
    val refusal = assertInstanceOf(IOException::class.java, refusal(keys())).message!!
    assertTrue("(we could not refresh Sigstore's keys: " in refusal, refusal)
  }

  @Test
  fun `does not wait for the network again straight away`() {
    sigstore.stop()
    val keys = keys(bundled = NEW_KEYS)
    repeat(2) { assertAccepts(keys) }
    assertEquals(1, failures.size)
  }

  @Test
  fun `keeps what it has if somebody else signs the keys`() {
    sigstore.publish(NEW_KEYS)
    assertAccepts(keys())
    sigstore.signer = newKey()
    sigstore.publish(OLD_KEYS)
    assertAccepts(keys())
    assertEquals(1, failures.size)
  }

  /** As if we had been stopped while writing it. */
  private fun truncate(
    name: String,
    toNothing: Boolean = false,
  ) {
    val file = File(folder, name)
    val content = file.readBytes()
    file.writeBytes(content.copyOf(if (toNothing) 0 else content.size / 2))
  }

  @ParameterizedTest
  @CsvSource(
    "root.json, false",
    "root.json, true",
    "timestamp.json, false",
    "timestamp.json, true",
    "snapshot.json, false",
    "snapshot.json, true",
    "targets.json, false",
    "targets.json, true",
    "targets/trusted_root.json, false",
    "targets/trusted_root.json, true",
  )
  fun `recovers from a damaged file`(
    name: String,
    isEmpty: Boolean,
  ) {
    sigstore.publish(OLD_KEYS)
    assertRefuses(keys())
    truncate(name, isEmpty)
    // There is nothing newer to fetch, so nothing else would have replaced the file.
    assertRefuses(keys())
    assertEquals(emptyList<Exception>(), failures)
    sigstore.publish(NEW_KEYS)
    assertAccepts(keys())
    assertEquals(emptyList<Exception>(), failures)
  }

  @Test
  fun `keeps the last keys when it discards a damaged file`() {
    sigstore.publish(NEW_KEYS)
    assertAccepts(keys())
    truncate("timestamp.json")
    sigstore.stop()
    assertAccepts(keys())
    assertEquals(1, failures.size)
    assertFalse(File(folder, "timestamp.json").exists())
  }

  @ParameterizedTest
  @ValueSource(booleans = [false, true])
  fun `uses the bundled keys if the last ones are damaged`(isEmpty: Boolean) {
    sigstore.publish(OLD_KEYS)
    assertRefuses(keys())
    truncate("targets/trusted_root.json", isEmpty)
    sigstore.stop()
    assertAccepts(keys(bundled = NEW_KEYS))
  }

  @ParameterizedTest
  @ValueSource(strings = ["{", ""])
  fun `keeps its files if it is the network that sends nonsense`(nonsense: String) {
    fun saved() = folder.walk().filter(File::isFile).associate { it.name to it.readText() }
    sigstore.publish(NEW_KEYS)
    assertAccepts(keys())
    val before = saved()
    sigstore.files["timestamp.json"] = nonsense
    assertAccepts(keys())
    assertEquals(1, failures.size)
    assertEquals(before, saved())
  }

  @Test
  fun `is not taken back to old keys because a file was damaged`() {
    sigstore.publish(OLD_KEYS)
    val old = sigstore.files.toMap()
    sigstore.publish(NEW_KEYS)
    assertAccepts(keys())
    truncate("timestamp.json")
    sigstore.files.putAll(old)
    assertAccepts(keys())
    assertEquals(1, failures.size)
  }

  private companion object {
    val NEW_KEYS = SigstoreKeys.bundledKeys()

    /** Without the certificate authority that vouched for the release that we test with. */
    val OLD_KEYS =
      NEW_KEYS.replace("2022-04-13T20:06:15Z", "2100-01-01T00:00:00Z")
  }
}

private fun newKey(): KeyPair =
  KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()

/** Publishes keys as Sigstore does, but signed by us. */
private class FakeSigstore {
  /** By their paths. */
  val files = mutableMapOf<String, String>()
  private var version = 0
  var signer = newKey()
  private val root = root(signer)
  private val server =
    HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
      createContext("/") { exchange ->
        val content = files[exchange.requestURI.path.removePrefix("/")]?.toByteArray()
        val status = if (content == null) 404 else 200
        exchange.sendResponseHeaders(status, content?.size?.toLong() ?: -1)
        exchange.use { content?.let(it.responseBody::write) }
      }
      start()
    }

  fun client(): SigstoreTufClient.Builder =
    SigstoreTufClient
      .builder()
      .tufMirror(URI("http://localhost:${server.address.port}/"), RootProvider { root })

  fun stop() = server.stop(0)

  fun publish(keys: String) {
    version++
    // The library insists on the second, although it is only for signing, which we never do.
    val targets =
      mapOf(
        "trusted_root.json" to keys,
        "signing_config.v0.2.json" to
          json(
            "mediaType" to text("application/vnd.dev.sigstore.signingconfig.v0.2+json"),
            "rekorTlogConfig" to json("selector" to text("ANY")),
            "tsaConfig" to json("selector" to text("ANY")),
          ).toString(),
      )
    val described =
      targets.map { (name, content) ->
        val bytes = content.toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        files["targets/$digest.$name"] = content
        name to json("hashes" to json("sha256" to text(digest)), "length" to number(bytes.size))
      }
    files["$version.targets.json"] =
      sign("targets", version, "targets" to json(*described.toTypedArray()))
    files["$version.snapshot.json"] = sign("snapshot", version, metaOf("targets.json"))
    files["timestamp.json"] = sign("timestamp", version, metaOf("snapshot.json"))
  }

  private fun metaOf(name: String) = "meta" to json(name to json("version" to number(version)))

  private fun root(key: KeyPair): String {
    val pem =
      "-----BEGIN PUBLIC KEY-----\n${Base64.getEncoder().encodeToString(key.public.encoded)}\n" +
        "-----END PUBLIC KEY-----\n"
    val role = json("keyids" to JsonArray(listOf(text(id(key)))), "threshold" to number(1))
    return sign(
      "root",
      1,
      "consistent_snapshot" to JsonPrimitive(true),
      "keys" to
        json(
          id(key) to
            json(
              "keytype" to text("ecdsa"),
              "keyval" to json("public" to text(pem)),
              "scheme" to text("ecdsa-sha2-nistp256"),
            ),
        ),
      "roles" to
        json("root" to role, "snapshot" to role, "targets" to role, "timestamp" to role),
    )
  }

  private fun sign(
    type: String,
    version: Int,
    vararg fields: Pair<String, JsonElement>,
  ): String {
    val signed =
      json(
        "_type" to text(type),
        "expires" to text(Instant.now().plus(Duration.ofDays(1)).toString()),
        "spec_version" to text("1.0.31"),
        "version" to number(version),
        *fields,
      )
    // TUF signs JSON with its fields in order, no spaces, and newlines as they are.
    val canonical = signed.toString().replace("\\n", "\n").toByteArray()
    val signature =
      Signature.getInstance("SHA256withECDSA").run {
        initSign(signer.private)
        update(canonical)
        sign().toHexString()
      }
    val signatures = listOf(json("keyid" to text(id(signer)), "sig" to text(signature)))
    return json("signatures" to JsonArray(signatures), "signed" to signed).toString()
  }

  private fun id(key: KeyPair) =
    MessageDigest.getInstance("SHA-256").digest(key.public.encoded).toHexString()

  private fun json(vararg fields: Pair<String, JsonElement>) =
    JsonObject(fields.toMap().toSortedMap())

  private fun text(value: String) = JsonPrimitive(value)

  private fun number(value: Int) = JsonPrimitive(value)
}

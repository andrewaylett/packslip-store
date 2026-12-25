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

import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest

/**
 * Copies one of this release's files to [output].
 *
 * What was written is only fit to use once this has returned, as it cannot be checked any sooner.
 *
 * @throws VerificationException if the file is not the one that the release describes
 * @throws IOException if we could not fetch it
 */
public fun VerifiedRelease.download(
  artifact: Artifact,
  fetcher: Fetcher,
  output: OutputStream,
) {
  require(artifact in statement.artifacts) { "${artifact.name} is from another release" }
  val url = artifact.url ?: throw IOException("The release does not say where ${artifact.name} is")
  val input = fetcher.open(url, stayOnHost = false) ?: throw IOException("There is nothing at $url")
  val digest = MessageDigest.getInstance("SHA-256")
  var size = 0L
  input.use {
    it.forEachChunk { buffer, count ->
      size += count
      if (size > artifact.size) refuse(artifact)
      digest.update(buffer, 0, count)
      output.write(buffer, 0, count)
    }
  }
  val isGenuine =
    size == artifact.size &&
      digest.digest().toHexString() == statement.digests.getValue(artifact.name)
  if (!isGenuine) refuse(artifact)
}

private fun refuse(artifact: Artifact): Nothing =
  throw VerificationException("${artifact.name} is not the file that its release describes")

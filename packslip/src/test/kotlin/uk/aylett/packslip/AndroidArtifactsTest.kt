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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AndroidArtifactsTest {
  private val arm64 = apk("arm64.apk", "aarch64")
  private val arm32 = apk("arm32.apk", "armv7")
  private val universal = apk("universal.apk", null)
  private val abis = listOf("arm64-v8a", "armeabi-v7a", "armeabi")

  @Test
  fun `the device's best ABI wins`() {
    assertEquals(
      Selection.Selected(arm64),
      listOf(universal, arm32, arm64).selectApk(abis),
    )
  }

  @Test
  fun `a universal APK beats a fallback`() {
    assertEquals(Selection.Selected(universal), listOf(arm32, universal).selectApk(abis))
  }

  @Test
  fun `another ABI will do if nothing else fits`() {
    assertEquals(Selection.Selected(arm32), listOf(arm32).selectApk(abis))
  }

  @Test
  fun `only APKs for Android will do`() {
    val artifacts =
      listOf(
        // A command-line build, such as one for Termux.
        arm64.copy(name = "tool.tar.gz", format = "tar.gz"),
        arm64.copy(name = "tool", format = "raw"),
        // Alpine Linux calls its packages APKs too.
        arm64.copy(name = "alpine.apk", os = "linux"),
      )
    assertEquals(Selection.NoMatch, artifacts.selectApk(abis))
  }

  @Test
  fun `two APKs for one ABI are ambiguous`() {
    val other = arm64.copy(name = "other.apk")
    assertEquals(Selection.Ambiguous(arm64, other), listOf(arm64, other).selectApk(abis))
  }

  @Test
  fun `an unknown ABI matches nothing`() {
    assertEquals(Selection.NoMatch, listOf(arm64, universal).selectApk(listOf("mips")))
  }

  private fun apk(
    name: String,
    arch: String?,
  ) = Artifact(name, size = 1, format = APK_FORMAT, os = "android", arch = arch)
}

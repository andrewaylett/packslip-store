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

/** Our convention, as Packslip does not name a format for Android's packages. See AGENTS.md. */
public const val APK_FORMAT: String = "apk"

private val archByAbi =
  mapOf(
    "arm64-v8a" to "aarch64",
    "armeabi-v7a" to "armv7",
    "x86_64" to "x86_64",
    "x86" to "i686",
    "riscv64" to "riscv64",
  )

/**
 * Chooses the APK for an Android device.
 *
 * Every ABI after the first is a fallback, so it is only considered if nothing fits the ones
 * before it. A universal APK fits the first.
 *
 * @param abis the ABIs that the device supports, best first, as in `Build.SUPPORTED_ABIS`
 */
public fun List<Artifact>.selectApk(
  abis: List<String>,
  variant: String? = null,
): Selection =
  abis
    .asSequence()
    .mapNotNull(archByAbi::get)
    .map { arch -> selectFor(Host("android", arch), listOf(APK_FORMAT), variant) }
    .firstOrNull { it != Selection.NoMatch }
    ?: Selection.NoMatch

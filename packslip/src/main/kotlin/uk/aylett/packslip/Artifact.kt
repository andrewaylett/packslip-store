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

/**
 * One of the files in a release. A null [os], [arch] or [libc] means that the file does not depend
 * on it.
 *
 * See <https://packslip.dev/release/v1/#platform-format-and-variant>.
 */
public data class Artifact(
  val name: String,
  val size: Long,
  val format: String,
  val os: String? = null,
  val arch: String? = null,
  val libc: String? = null,
  val variant: String? = null,
  val url: String? = null,
  /** Where to find evidence of how the file was built. */
  val provenance: Set<String> = emptySet(),
)

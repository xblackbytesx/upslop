// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop

/**
 * What UpSlop must tell everyone who gets it (decision 24): its own
 * copyright, license, warranty disclaimer and where the source is
 * (AGPL sections 5 and 6), and the notices of everything it ships with.
 * A new dependency in the APK gets an entry in [components] in the same
 * change.
 */
object Legal {
    const val SOURCE_URL = "https://github.com/xblackbytesx/upslop"
    const val COPYRIGHT = "Copyright (C) 2026 xblackbytesx"

    const val NOTICE =
        "UpSlop is free software: you can redistribute it and/or modify it under the terms of the " +
            "GNU Affero General Public License as published by the Free Software Foundation, either " +
            "version 3 of the License, or (at your option) any later version.\n\n" +
            "UpSlop is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; " +
            "without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. " +
            "See the GNU Affero General Public License for more details."

    /** A license text bundled in assets/licenses. */
    enum class License(val title: String, val asset: String) {
        AGPL("GNU Affero General Public License 3.0", "licenses/AGPL-3.0.txt"),
        APACHE("Apache License 2.0", "licenses/Apache-2.0.txt"),
        BSD2("BSD 2-Clause License", "licenses/commonmark-BSD-2-Clause.txt"),
        OFL("SIL Open Font License 1.1", "licenses/figtree-OFL.txt"),
    }

    data class Component(val name: String, val by: String, val license: License, val notice: String? = null)

    val components = listOf(
        Component("Android Jetpack (AndroidX): Compose, Material 3, Navigation 3, Lifecycle, Activity, Core", "The Android Open Source Project", License.APACHE),
        Component("Media3 ExoPlayer", "The Android Open Source Project", License.APACHE),
        Component("Accompanist", "Google", License.APACHE),
        Component("Guava", "Google", License.APACHE),
        Component("Kotlin standard library", "JetBrains s.r.o. and contributors", License.APACHE),
        Component(
            "kotlinx.coroutines", "JetBrains s.r.o. and contributors", License.APACHE,
            notice = "kotlinx.coroutines library.\nCopyright 2016-2024 JetBrains s.r.o and contributors",
        ),
        Component("kotlinx.serialization", "JetBrains s.r.o. and contributors", License.APACHE),
        Component("Compose Multiplatform libraries", "JetBrains s.r.o. and contributors", License.APACHE),
        Component("OkHttp and Okio", "Square, Inc.", License.APACHE),
        Component("Coil", "Coil Contributors", License.APACHE),
        Component("JSpecify annotations", "The JSpecify Authors", License.APACHE),
        Component("commonmark-java", "Copyright (c) 2015, Atlassian Pty Ltd", License.BSD2),
        Component("Figtree font", "Copyright 2022 The Figtree Project Authors", License.OFL),
    )
}

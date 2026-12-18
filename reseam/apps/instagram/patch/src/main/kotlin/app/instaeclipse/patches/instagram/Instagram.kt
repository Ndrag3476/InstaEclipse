// SPDX-FileCopyrightText: 2026 InstaEclipse contributors
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.instaeclipse.patches.instagram

import app.reseam.patch.CompatiblePackage
import app.reseam.patch.invoke

/** Instagram builds this bundle knows how to patch. */
val INSTAGRAM: CompatiblePackage = "com.instagram.android"("457.0.0.55.73")

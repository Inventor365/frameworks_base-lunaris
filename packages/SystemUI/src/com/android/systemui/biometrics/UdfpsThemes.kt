/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.biometrics

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.UserHandle
import android.provider.Settings
import org.json.JSONException
import org.json.JSONObject

/** UDFPS icon and animation overlays chosen in the theme store. */
object UdfpsThemes {
    const val SETTING = Settings.Secure.THEME_CUSTOMIZATION_OVERLAY_PACKAGES
    const val CATEGORY_ICON = "android.theme.customization.udfps_icon"
    const val CATEGORY_ANIMATION = "android.theme.customization.udfps_animation"
    const val ICON = "udfps_icon"
    const val ANIMATION = "udfps_animation"

    const val ICON_TYPE_THEME = 0
    const val ICON_TYPE_CUSTOM = 1

    class Resource(val resources: Resources, val id: Int)

    /** The overlay package applied for [category], or null when none is. */
    @JvmStatic
    fun overlayPackage(context: Context, category: String): String? {
        val overlays =
            Settings.Secure.getStringForUser(
                context.contentResolver,
                SETTING,
                UserHandle.USER_CURRENT,
            ) ?: return null
        return try {
            JSONObject(overlays).optString(category).ifEmpty { null }
        } catch (e: JSONException) {
            null
        }
    }

    /** The drawable [name] read from the overlay package [pkg] itself. */
    @JvmStatic
    fun findDrawable(context: Context, pkg: String?, name: String): Resource? {
        if (pkg == null) return null
        val res =
            try {
                context.packageManager.getResourcesForApplication(pkg)
            } catch (e: PackageManager.NameNotFoundException) {
                return null
            }
        val id = res.getIdentifier(name, "drawable", pkg)
        return if (id != 0) Resource(res, id) else null
    }

    /** Whether the user picked their own image, which takes precedence over the theme icon. */
    @JvmStatic
    fun hasCustomImage(context: Context): Boolean {
        val resolver = context.contentResolver
        return Settings.System.getIntForUser(
            resolver,
            Settings.System.UDFPS_ICON_TYPE,
            ICON_TYPE_THEME,
            UserHandle.USER_CURRENT,
        ) == ICON_TYPE_CUSTOM &&
            !Settings.System.getStringForUser(
                    resolver,
                    Settings.System.UDFPS_CUSTOM_FP_ICON_PATH,
                    UserHandle.USER_CURRENT,
                )
                .isNullOrEmpty()
    }

    /** Whether neither a theme icon nor a custom image replaces the stock icon. */
    @JvmStatic
    fun isDefaultIcon(context: Context): Boolean =
        !hasCustomImage(context) &&
            findDrawable(context, overlayPackage(context, CATEGORY_ICON), ICON) == null
}

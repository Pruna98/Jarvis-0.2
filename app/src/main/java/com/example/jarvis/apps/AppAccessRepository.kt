
package com.example.jarvis.apps

import android.content.Context
import android.content.SharedPreferences

class AppAccessRepository(
    context: Context
) {

    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(
            "jarvis_app_access",
            Context.MODE_PRIVATE
        )

    companion object {
        private const val KEY_ALLOWED_PACKAGES = "allowed_packages"
    }

    fun isPackageAllowed(packageName: String): Boolean {
        if (packageName.isBlank()) return false

        return getAllowedPackages().contains(packageName)
    }

    fun getAllowedPackages(): Set<String> {
        return preferences.getStringSet(
            KEY_ALLOWED_PACKAGES,
            emptySet()
        )?.toSet() ?: emptySet()
    }

    fun setPackageAllowed(
        packageName: String,
        allowed: Boolean
    ): Boolean {

        val normalized = packageName.trim()

        if (
            normalized.isBlank() ||
            normalized.length > 255 ||
            !normalized.matches(
                Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
            )
        ) {
            return false
        }

        val packages = getAllowedPackages().toMutableSet()

        if (allowed) {
            packages.add(normalized)
        } else {
            packages.remove(normalized)
        }

        return preferences.edit()
            .putStringSet(KEY_ALLOWED_PACKAGES, packages)
            .commit()
    }

    fun revokeAllAccess(): Boolean {
        return preferences.edit()
            .remove(KEY_ALLOWED_PACKAGES)
            .commit()
    }
}

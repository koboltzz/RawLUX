// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process

internal fun Context.luxSnapshot(names: Set<String> = SettingsBackup.KNOWN_STORES): LuxStores =
    names.associateWith { name ->
        getSharedPreferences(name, Context.MODE_PRIVATE).all.filterValues { it != null }.mapValues { it.value!! }
    }

/** Only a newer RawLUX signed by the same publisher can request the
 * snapshot. No file paths are exposed, no query/insert/update/delete API. */
class LuxSettingsProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val app = checkNotNull(context)
        val uid = Binder.getCallingUid()
        // ContentProvider.getCallingPackage verifies ownership through AppOps.
        val pkg = callingPackage ?: throw SecurityException("Missing caller")
        if (mode != "r" || uri.toString() != "content://${app.packageName}.settings${LuxMigration.PATH}" ||
            !LuxMigration.older(app.packageName, pkg) ||
            app.packageManager.checkSignatures(Process.myUid(), uid) != PackageManager.SIGNATURE_MATCH)
            throw SecurityException("RawLUX transfer not allowed")
        return openPipeHelper(uri, "application/json", null, app.applicationContext) { pipe, _, _, _, ctx ->
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe).use { out ->
                    val settings = checkNotNull(ctx).luxSnapshot().mapValues { (name, entries) ->
                        entries.filterKeys { key -> LuxMigration.portable(name, key) }
                    }
                    out.write(SettingsBackup.toJson(settings).toByteArray(Charsets.UTF_8))
                }
            }
        }
    }
}

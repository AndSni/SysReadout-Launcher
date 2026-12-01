package com.asnidev.sysreadout.apps

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.LauncherApps
import android.os.Bundle
import android.widget.Toast

/**
 * Android sends "add to home screen" requests (e.g. a web page from Chrome) to
 * the default home app. Any app can send one with any label, so the user
 * confirms here first; only then does the shortcut appear in the drawer.
 * Widget requests are declined: SysReadout has no widgets.
 */
class PinShortcutActivity : Activity() {

    private var dialog: AlertDialog? = null
    private var accepted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = runCatching {
            getSystemService(LauncherApps::class.java).getPinItemRequest(intent)
        }.getOrNull()
        if (request == null || !request.isValid) {
            toast("that request is no longer valid")
            finish()
            return
        }
        if (request.requestType != LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
            if (request.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET) {
                toast("sysreadout can only add shortcuts, not widgets")
            }
            finish()
            return
        }
        val label = request.shortcutInfo?.shortLabel ?: "shortcut"
        val from = appLabel(request.shortcutInfo?.`package`)
        // A rotation recreates the activity and shows the dialog again; nothing is accepted until "add".
        dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("add to drawer?")
            .setMessage("\"$label\"\nfrom $from")
            .setPositiveButton("add") { _, _ ->
                if (accepted) return@setPositiveButton
                accepted = true
                // The asking app can cancel while the dialog is open.
                val ok = request.isValid && runCatching { request.accept() }.getOrDefault(false)
                toast(if (ok) "\"$label\" added to the drawer" else "that request is no longer valid")
            }
            .setNegativeButton("cancel", null)
            .setOnDismissListener { finish() }
            .create()
            .apply { setCanceledOnTouchOutside(true) }
        dialog?.show()
    }

    override fun onDestroy() {
        // Recreated on rotation: drop the old dialog without finishing the new activity.
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
        super.onDestroy()
    }

    /** The asking app's name; its package name when the app is hidden or gone. */
    private fun appLabel(pkg: String?): String {
        if (pkg == null) return "an unknown app"
        return runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
            .getOrDefault(pkg)
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}

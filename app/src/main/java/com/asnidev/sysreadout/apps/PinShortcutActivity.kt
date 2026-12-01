package com.asnidev.sysreadout.apps

import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.content.pm.LauncherApps
import android.os.Build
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
        // The asking app writes the label: one short line, so it can't fake a "from" line of its own.
        val label = clean(request.shortcutInfo?.shortLabel?.toString()).ifEmpty { "shortcut" }
        val pkg = request.shortcutInfo?.`package`
        val from = clean(appLabel(pkg)) + if (pkg != null) " ($pkg)" else ""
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
        // No "add" through an overlay another app draws on top (tapjacking).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dialog?.window?.setHideOverlayWindows(true)
        dialog?.show()
        dialog?.getButton(DialogInterface.BUTTON_POSITIVE)?.filterTouchesWhenObscured = true
    }

    private fun clean(s: String?): String =
        s.orEmpty().filterNot { it.isISOControl() }.trim().let { if (it.length > MAX_LABEL) it.take(MAX_LABEL) + "…" else it }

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

    private companion object {
        const val MAX_LABEL = 40
    }
}

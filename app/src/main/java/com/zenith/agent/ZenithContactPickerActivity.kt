package com.zenith.agent

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.widget.Toast

/**
 * Uses Android's system phone-contact picker so ZENITH does not need broad
 * READ_CONTACTS access. The selected number is used only to open an SMS draft.
 */
class ZenithContactPickerActivity : Activity() {

    companion object {
        const val EXTRA_MESSAGE = "com.zenith.agent.extra.SMS_MESSAGE"
        const val EXTRA_REQUESTED_NAME = "com.zenith.agent.extra.REQUESTED_CONTACT_NAME"
        private const val REQUEST_PICK_PHONE = 7301
    }

    private var message: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        message = intent.getStringExtra(EXTRA_MESSAGE).orEmpty()
        val requestedName = intent.getStringExtra(EXTRA_REQUESTED_NAME).orEmpty()

        if (message.isBlank() || message.length > 500) {
            finish()
            return
        }

        val picker = Intent(
            Intent.ACTION_PICK,
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        ).apply {
            putExtra(Intent.EXTRA_TITLE, if (requestedName.isBlank()) {
                "Choose a contact"
            } else {
                "Choose $requestedName"
            })
        }

        try {
            startActivityForResult(picker, REQUEST_PICK_PHONE)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No contact picker is available", Toast.LENGTH_SHORT).show()
            finish()
        } catch (_: SecurityException) {
            Toast.makeText(this, "Unable to open contacts", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    @Deprecated("Uses the platform contact picker result contract for Android 11 compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_PHONE) return

        if (resultCode != RESULT_OK || data?.data == null) {
            ZenithOverlayService.updateStatus("Paused")
            finish()
            return
        }

        val selected = readSelectedPhone(data.data!!)
        if (selected.isNullOrBlank()) {
            Toast.makeText(this, "That contact has no available phone number", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val composer = Intent(
            Intent.ACTION_SENDTO,
            Uri.fromParts("smsto", selected, null)
        ).apply {
            putExtra("sms_body", message)
        }

        try {
            ZenithOverlayService.updateStatus("Review message")
            startActivity(composer)
        } catch (_: ActivityNotFoundException) {
            ZenithOverlayService.updateStatus("Paused")
            Toast.makeText(this, "No SMS app is available", Toast.LENGTH_SHORT).show()
        } finally {
            finish()
        }
    }

    private fun readSelectedPhone(uri: Uri): String? {
        val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER)
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, projection, null, null, null)
            if (cursor != null && cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                if (index >= 0) cursor.getString(index)?.trim()?.takeIf { it.isNotEmpty() } else null
            } else {
                null
            }
        } catch (_: SecurityException) {
            null
        } catch (_: RuntimeException) {
            null
        } finally {
            cursor?.close()
        }
    }
}

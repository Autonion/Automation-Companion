package com.autonion.automationcompanion.automation.actions.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Data
import android.provider.ContactsPickerSessionContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.autonion.automationcompanion.automation.actions.models.SmsRecipients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun pickPhoneIntent(): Intent = if (Build.VERSION.SDK_INT >= 37) {
    Intent(ContactsPickerSessionContract.ACTION_PICK_CONTACTS).apply {
        putExtra(Intent.EXTRA_USE_SYSTEM_CONTACTS_PICKER, true)
        putStringArrayListExtra(
            ContactsPickerSessionContract.EXTRA_PICK_CONTACTS_REQUESTED_DATA_FIELDS,
            arrayListOf(Phone.CONTENT_ITEM_TYPE)
        )
    }
} else Intent(Intent.ACTION_PICK, Phone.CONTENT_URI)

// The result URI grants access to the selection only. Never follow it to a contact record.
internal fun readPickedNumbers(resolver: ContentResolver, uri: Uri): List<String> {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return emptyList()
    val numbers = linkedSetOf<String>()
    val session = Build.VERSION.SDK_INT >= 37
    val projection = if (session) arrayOf(Data.DATA1, Data.MIMETYPE) else arrayOf(Phone.NUMBER)
    try {
        resolver.query(uri, projection, null, null, null)?.use { cursor ->
            val numberColumn = cursor.getColumnIndexOrThrow(Phone.NUMBER)
            val mimeColumn = cursor.getColumnIndex(Data.MIMETYPE)
            while (cursor.moveToNext()) {
                if (mimeColumn >= 0 && cursor.getString(mimeColumn) != Phone.CONTENT_ITEM_TYPE) continue
                cursor.getString(numberColumn)?.let(SmsRecipients::number)?.let(numbers::add)
            }
        }
    } catch (_: RuntimeException) {
        // A temporary URI grant can expire or a third-party provider can reject a column.
        return emptyList()
    }
    return numbers.toList()
}

@Composable
internal fun rememberPhoneNumberPicker(onNumber: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val select by rememberUpdatedState(onNumber)
    var choices by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    fun manual() = Toast.makeText(context, "Couldn’t read a phone number. Enter it manually.", Toast.LENGTH_LONG).show()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data
            scope.launch {
                val numbers = withContext(Dispatchers.IO) {
                    uri?.let { readPickedNumbers(context.contentResolver, it) }.orEmpty()
                }
                when (numbers.size) {
                    0 -> manual()
                    1 -> select(numbers.single())
                    else -> choices = ArrayList(numbers)
                }
            }
        }
    }
    if (choices.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { choices = arrayListOf() },
            title = { Text("Choose a number") },
            text = {
                androidx.compose.foundation.lazy.LazyColumn {
                    items(choices.size) { i ->
                        val number = choices[i]
                        TextButton(onClick = { choices = arrayListOf(); select(number) }) { Text(number) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choices = arrayListOf() }) { Text("Cancel") } }
        )
    }
    return {
        try {
            launcher.launch(pickPhoneIntent())
        } catch (_: ActivityNotFoundException) {
            manual()
        } catch (_: SecurityException) {
            manual()
        }
    }
}

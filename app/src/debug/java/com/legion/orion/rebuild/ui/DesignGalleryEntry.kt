package com.legion.orion.rebuild.ui

import android.content.Intent
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.legion.orion.rebuild.gallery.DesignGalleryActivity

@Composable
internal fun DesignGalleryEntry(dismissProjects: () -> Unit) {
    val context = LocalContext.current
    TextButton(onClick = {
        dismissProjects()
        context.startActivity(Intent(context, DesignGalleryActivity::class.java))
    }) { Text("Design gallery") }
}

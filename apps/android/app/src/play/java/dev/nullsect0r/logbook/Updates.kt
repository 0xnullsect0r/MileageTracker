package dev.nullsect0r.logbook

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.nullsect0r.logbook.ui.SecondaryButton
import dev.nullsect0r.logbook.ui.theme.LocalPalette

/** Play flavour: Play updates the app; the button opens the listing. */
object Updates {
    /** Parity with the GitHub flavour (nothing is checked on open here). */
    var checkOnOpen = true

    @Composable
    fun Row() {
        val ctx = LocalContext.current
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Updates come from Google Play.", style = MaterialTheme.typography.bodyLarge, color = LocalPalette.current.ink)
            SecondaryButton("Open in Play", onClick = {
                val id = ctx.packageName
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=$id".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { ctx.startActivity(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$id".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            })
        }
    }
}

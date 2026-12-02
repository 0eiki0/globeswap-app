package tech.eiki.globeswap.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import tech.eiki.globeswap.R

// Fotos, die die Prüfung auf dem Server auffällig fand, kommen trotzdem an, werden aber erst verdeckt gezeigt.
// Unschärfe gibt es erst ab Android 12 – davor deckt eine undurchsichtige Fläche das Foto ganz ab.

private val canBlur get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** Macht ein verdecktes Foto unkenntlich (für das Bild selbst, die Fläche kommt mit [SensitiveCover] darüber). */
fun Modifier.sensitiveBlur(covered: Boolean, shape: Shape): Modifier =
    if (covered && canBlur) blur(48.dp, BlurredEdgeTreatment(shape)) else this

/**
 * Fläche über einem verdeckten Foto, mit Hinweis auf möglicherweise anstößige Inhalte.
 * [compact]: nur das Symbol (kleine Vorschau in der Chat-Liste).
 */
@Composable
fun BoxScope.SensitiveCover(shape: Shape, compact: Boolean = false) {
    val scrim = if (canBlur) Color.Black.copy(alpha = 0.35f) else MaterialTheme.colorScheme.inverseSurface
    val ink = if (canBlur) Color.White else MaterialTheme.colorScheme.inverseOnSurface
    Box(Modifier.matchParentSize().clip(shape).background(scrim), contentAlignment = Alignment.Center) {
        if (compact) {
            Icon(Icons.Default.VisibilityOff, contentDescription = stringResource(R.string.sensitive_photo), tint = ink, modifier = Modifier.size(24.dp))
        } else {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = ink, modifier = Modifier.size(36.dp))
                Spacer(Modifier.size(10.dp))
                Text(
                    stringResource(R.string.sensitive_photo),
                    color = ink,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    stringResource(R.string.tap_to_show_photo),
                    color = ink.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

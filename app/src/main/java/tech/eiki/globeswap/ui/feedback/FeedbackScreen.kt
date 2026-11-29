package tech.eiki.globeswap.ui.feedback

import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.eiki.globeswap.R
import tech.eiki.globeswap.data.FeedbackCategory
import tech.eiki.globeswap.data.ServiceLocator
import tech.eiki.globeswap.data.userMessage
import tech.eiki.globeswap.ui.LegalLinks
import tech.eiki.globeswap.util.appString

/** Höchstlänge einer Rückmeldung – gleich wie im Server (maxFeedbackLen). */
const val MAX_FEEDBACK_LENGTH = 2000

class FeedbackViewModel : ViewModel() {
    private val repo = ServiceLocator.repository
    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    /** Meldung für einen Toast; bei Erfolg zusätzlich [done]. */
    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()
    private val _done = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val done: SharedFlow<Unit> = _done.asSharedFlow()

    fun send(category: FeedbackCategory, message: String) {
        if (_sending.value) return
        _sending.value = true
        viewModelScope.launch {
            runCatching { repo.sendFeedback(category, message.trim()) }
                .onSuccess { _toasts.emit(appString(R.string.feedback_sent)); _done.emit(Unit) }
                .onFailure {
                    Log.w("FeedbackViewModel", "Feedback", it)
                    _toasts.emit(appString(R.string.error_with_reason, appString(R.string.could_not_send_feedback), it.userMessage()))
                }
            _sending.value = false
        }
    }
}

/** Feedback & Problem melden: Rückmeldung an das Team, ohne die App zu verlassen (auch für Kinderschutz). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedbackScreen(onBack: () -> Unit, vm: FeedbackViewModel = viewModel()) {
    val context = LocalContext.current
    val sending by vm.sending.collectAsStateWithLifecycle()
    LaunchedEffect(vm) { vm.toasts.collect { Toast.makeText(context, it, Toast.LENGTH_LONG).show() } }
    LaunchedEffect(vm) { vm.done.collect { onBack() } }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.feedback)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back)) }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            FeedbackForm(sending = sending, onSend = vm::send)
        }
    }
}

/** Das Formular für sich (testbar ohne ViewModel). */
@Composable
internal fun FeedbackForm(
    sending: Boolean,
    onSend: (FeedbackCategory, String) -> Unit,
    initialCategory: FeedbackCategory = FeedbackCategory.PROBLEM,
) {
    val uri = LocalUriHandler.current
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    var text by rememberSaveable { mutableStateOf("") }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.feedback_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.feedback_topic),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp),
        )
        Column {
            FeedbackCategory.entries.forEach { option ->
                Row(
                    Modifier.fillMaxWidth()
                        .selectable(selected = category == option, enabled = !sending, onClick = { category = option })
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = category == option, onClick = null, enabled = !sending)
                    Text(stringResource(option.label), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        if (category == FeedbackCategory.CHILD_SAFETY) {
            Text(
                stringResource(R.string.feedback_child_safety_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = { uri.openUri(LegalLinks.childSafety) }) {
                Text(stringResource(R.string.child_safety_standards))
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.padding(start = 6.dp).size(18.dp))
            }
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.take(MAX_FEEDBACK_LENGTH) },
            label = { Text(stringResource(R.string.feedback_message)) },
            supportingText = { Text("${text.length}/$MAX_FEEDBACK_LENGTH") },
            enabled = !sending,
            minLines = 5,
            modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
        )
        Text(
            stringResource(R.string.feedback_privacy),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = { onSend(category, text) },
            enabled = !sending && text.isNotBlank(),
            modifier = Modifier.align(Alignment.End),
        ) {
            if (sending) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Text(stringResource(R.string.feedback_send))
            }
        }
    }
}

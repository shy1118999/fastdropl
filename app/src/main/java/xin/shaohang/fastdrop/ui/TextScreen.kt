package xin.shaohang.fastdrop.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import xin.shaohang.fastdrop.core.SharedText

@Composable
fun TextScreen(draft: String, onDraft: (String) -> Unit, onSend: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    BackHandler(onBack = onBack)

    fun update(value: String) {
        if (SharedText.fits(value)) onDraft(value) else context.toast("文字太长，请存成文件后发送")
    }

    Page(title = "发送文字", onBack = onBack) {
        OutlinedTextField(
            value = draft,
            onValueChange = ::update,
            modifier = Modifier.fillMaxWidth().weight(1f),
            placeholder = { Text("输入或粘贴要发送的文字、链接") },
        )
        Row {
            TextButton(onClick = {
                val pasted = context.clipboardText()
                if (pasted == null) context.toast("剪贴板里没有文字") else update(draft + pasted)
            }) { Text("粘贴") }
            TextButton(onClick = { onDraft("") }, enabled = draft.isNotEmpty()) { Text("清除") }
        }
        Button(onClick = onSend, enabled = draft.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("发送")
        }
    }
}

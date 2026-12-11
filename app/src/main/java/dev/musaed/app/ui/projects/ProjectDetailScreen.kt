package dev.musaed.app.ui.projects

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.musaed.app.ui.chat.ChatViewModel

/**
 * One project: its standing instructions, its chats, and a button that starts a new chat that
 * inherits them.
 */
@Composable
fun ProjectDetailScreen(
    viewModel: ChatViewModel,
    projectId: String,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    onNewChat: () -> Unit
) {
    val projects by viewModel.projects.collectAsState()
    val conversations by viewModel.conversations.collectAsState()
    val project = projects.firstOrNull { it.id == projectId }

    var draft by remember(projectId) { mutableStateOf(project?.instructions.orEmpty()) }

    if (project == null) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Text("المشروع ده مش موجود.", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onBack, modifier = Modifier.padding(top = 12.dp)) { Text("رجوع") }
        }
        return
    }

    val chats = conversations.filter { it.projectId == projectId }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
            }
            Text(project.name, style = MaterialTheme.typography.titleLarge)
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("تعليمات المشروع", style = MaterialTheme.typography.titleSmall)
            }
            item {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("مثال: كل رد بالعربي، وابدأ بملخص في سطرين.") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 260.dp),
                    textStyle = MaterialTheme.typography.bodyMedium
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.updateProject(project.copy(instructions = draft)) }) {
                        Text("حفظ")
                    }
                    Button(onClick = {
                        viewModel.newChatInProject(projectId)
                        onNewChat()
                    }) { Text("محادثة جديدة في المشروع") }
                }
            }
            item {
                Text(
                    "المحادثات (${chats.size})",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            if (chats.isEmpty()) {
                item {
                    Text(
                        "مفيش محادثات في المشروع لسه.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(chats, key = { it.id }) { conversation ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            viewModel.openChat(conversation.id)
                            onOpenChat(conversation.id)
                        }
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(conversation.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        Text(
                            "${conversation.messages.size} رسالة",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

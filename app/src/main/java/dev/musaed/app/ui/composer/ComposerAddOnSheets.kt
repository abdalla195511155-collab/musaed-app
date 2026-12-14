package dev.musaed.app.ui.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.musaed.app.data.composer.AddOnComponent
import dev.musaed.app.data.composer.ComponentSkill

/**
 * The add-ons, over the chat, the way the design draws them.
 *
 * One sheet, two pages: the list, and the add-on that was opened. The page's own back arrow returns
 * to the list, so the sheet never stacks on itself and the chat stays behind it either way.
 *
 * The heights are the sheet's own: the list takes almost the whole screen, the add-on page a little
 * less, which is how the frames draw them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposerAddOnsSheet(
    components: List<AddOnComponent>,
    selectedId: String?,
    openComponentId: String?,
    onDismiss: () -> Unit,
    onOpenComponent: (AddOnComponent) -> Unit,
    onBackToList: () -> Unit,
    onManage: () -> Unit,
    onSelectSkill: (AddOnComponent, ComponentSkill) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val component = components.firstOrNull { it.id == openComponentId }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        if (component == null) {
            AddOnComponentsContent(
                components = components,
                selectedId = selectedId,
                onOpenComponent = onOpenComponent,
                onManage = onManage,
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.94f),
                sheet = true,
                onBack = onDismiss
            )
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.90f)
            ) {
                AddOnDetailScreen(
                    component = component,
                    selectedSkillId = selectedId,
                    onBack = onBackToList,
                    onSelectSkill = { owner, skill ->
                        onSelectSkill(owner, skill)
                        onDismiss()
                    },
                    onManage = onManage,
                    sheet = true
                )
            }
        }
    }
}

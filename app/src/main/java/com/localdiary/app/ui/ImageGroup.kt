package com.localdiary.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.localdiary.app.images.ImageStore

internal fun editorItems(blocks: List<EditableBlock>): List<List<EditableBlock>> {
    val items = mutableListOf<MutableList<EditableBlock>>()
    blocks.forEach { block ->
        val previous = items.lastOrNull()?.last()
        if (block.imageName != null && block.imageGroupId != null && previous?.imageName != null &&
            previous.imageGroupId == block.imageGroupId) items.last().add(block)
        else items.add(mutableListOf(block))
    }
    return items
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ImageGroup(blocks: List<EditableBlock>, images: ImageStore, canDelete: Boolean,
    onImage: (String) -> Unit, removeImage: (String) -> Unit) {
    var menuId by remember { mutableStateOf<String?>(null) }
    val columns = if (blocks.size == 4) 2 else blocks.size
    val bitmaps = blocks.map { block -> key(block.id) {
        localBitmap(block.imageName!!, images, if (blocks.size == 1) 1100 else 600)
    } }
    val widestAspect = bitmaps.mapNotNull { it?.getOrNull() }.maxOfOrNull { it.width.toFloat() / it.height } ?: 1f
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val imageWidth = (maxWidth - 8.dp * (columns - 1)) / columns
        val imageHeight = imageWidth / widestAspect
        Column(Modifier.fillMaxWidth().testTag("image-group-${blocks.first().imageGroupId ?: blocks.first().id}"),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { block ->
                        Box(Modifier.weight(1f).testTag("image-cell-${block.id}")) {
                            LocalImageContent(bitmaps[blocks.indexOf(block)],
                                Modifier.fillMaxWidth().height(imageHeight)
                                    .clip(RoundedCornerShape(12.dp))
                                    .combinedClickable(onClick = { onImage(block.imageName!!) },
                                        onLongClickLabel = if (canDelete) "图片操作" else null,
                                        onLongClick = if (canDelete) ({ menuId = block.id }) else null),
                                contentScale = ContentScale.Crop)
                            DropdownMenu(expanded = canDelete && menuId == block.id, onDismissRequest = { menuId = null }) {
                                DropdownMenuItem(text = { Text("删除图片", color = MaterialTheme.colorScheme.error) },
                                    onClick = { menuId = null; removeImage(block.id) })
                            }
                        }
                    }
                }
            }
        }
    }
}

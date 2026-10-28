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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.localdiary.app.images.ImageStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil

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
    val ratios = blocks.map { block -> key(block.id) {
        val ratio by produceState<Result<Float>?>(null, block.imageName) {
            value = withContext(Dispatchers.IO) { runCatching { images.aspectRatio(block.imageName!!) } }
        }
        ratio?.getOrNull()
    } }
    val widestAspect = ratios.filterNotNull().maxOrNull() ?: 1f
    val single = blocks.size == 1
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val imageWidth = (maxWidth - 8.dp * (columns - 1)) / columns
        val imageHeight = if (single && widestAspect < 1f) minOf(imageWidth / widestAspect, 360.dp) else imageWidth / widestAspect
        val singleWidth = if (single) imageHeight * widestAspect else imageWidth
        val pixelWidth = with(LocalDensity.current) { ceil(singleWidth.toPx()).toInt().coerceAtLeast(1) }
        val pixelHeight = with(LocalDensity.current) { ceil(imageHeight.toPx()).toInt().coerceAtLeast(1) }
        Column(Modifier.fillMaxWidth().testTag("image-group-${blocks.first().imageGroupId ?: blocks.first().id}"),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (single) Arrangement.Center else Arrangement.spacedBy(8.dp)) {
                    row.forEach { block ->
                        key(block.id) {
                            val decoded by produceState<Result<android.graphics.Bitmap>?>(null, block.imageName, pixelWidth, pixelHeight, single) {
                                value = null
                                value = withContext(Dispatchers.IO) {
                                    runCatching { images.decodeForDisplay(block.imageName!!, pixelWidth, pixelHeight, crop = !single) }
                                }
                            }
                            Box((if (single) Modifier.width(singleWidth) else Modifier.weight(1f)).testTag("image-cell-${block.id}")) {
                                LocalImageContent(decoded,
                                    Modifier.fillMaxWidth().height(imageHeight)
                                        .clip(RoundedCornerShape(12.dp))
                                        .combinedClickable(onClick = { onImage(block.imageName!!) },
                                            onLongClickLabel = if (canDelete) "图片操作" else null,
                                            onLongClick = if (canDelete) ({ menuId = block.id }) else null),
                                    contentScale = if (single) ContentScale.Fit else ContentScale.Crop)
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
}
